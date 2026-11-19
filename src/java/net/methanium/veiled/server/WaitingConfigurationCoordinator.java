package net.methanium.veiled.server;
import net.methanium.veiled.server.hosting.map.HostedMapService;

import net.methanium.veiled.game.content.*;
import net.methanium.veiled.game.session.state.*;

import net.methanium.veiled.server.runtime.*;
import net.methanium.veiled.server.setup.*;

import java.util.ArrayList;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import net.methanium.veiled.network.payload.setup.snapshot.SetupSnapshotPayload;
import net.methanium.veiled.network.view.setup.roster.RosterSetupView;
import net.methanium.veiled.network.view.setup.settings.GameSettingsView;

import net.methanium.veiled.config.model.WaitingRosterConfig;
import net.methanium.veiled.config.validation.ConfigValidator;
import net.methanium.veiled.config.model.GameConfig;
import net.methanium.veiled.config.model.GameConfigOverrides;
import net.methanium.veiled.config.model.GameConfigResolver;
import net.methanium.veiled.config.validation.GameConfigValidator;
import net.methanium.veiled.config.settings.GameSettingKey;
import net.methanium.veiled.config.model.WaitingConfig;
import net.methanium.veiled.game.session.state.GameSession;
import net.methanium.veiled.game.content.role.roster.model.RosterConfiguration;
import net.methanium.veiled.game.content.role.roster.model.RosterCounts;
import net.methanium.veiled.game.content.role.roster.search.RosterConfigurationValidator;
import net.methanium.veiled.game.session.state.MatchParameters;
import net.methanium.veiled.game.content.role.synergy.RoleSynergyIssue;
import net.methanium.veiled.game.content.role.synergy.RoleSynergyKind;
import net.methanium.veiled.network.view.reference.PublicRoleRuleView;
import net.methanium.veiled.network.view.reference.PublicRuleArgumentView;
import net.methanium.veiled.network.payload.setup.roster.RolePoolOperation;
import net.methanium.veiled.map.model.MapDefinition;
import net.methanium.veiled.map.validation.ValidationIssue;
import net.methanium.veiled.network.view.setup.room.MatchSetupView;
import net.minecraft.server.level.ServerPlayer;


public final class WaitingConfigurationCoordinator {
    private final GameManager manager;
    private final HostedMapService hostedMaps;
    private final WaitingConfigurationCommit commit;
    private final SetupProjectionBuilder projection;
    private final SetupPublicationScheduler publication;
    private net.methanium.veiled.network.view.reference.BookReferenceView cachedBookReference;
    private BookInputs cachedBookInputs;
    private boolean rosterAdaptationPending;
    private record BookInputs(UUID matchId, RosterConfiguration configuration, Set<String> setupGuaranteed, List<PublicRoleRuleView> rules) {}
    private final PublicReferenceProjector references = new PublicReferenceProjector();
    private UUID lastReferenceMatchId;
    private UUID activeReferenceMatchId;
    UUID lastReferenceMatchId() { return lastReferenceMatchId; }
    long waitingReferenceRevision() { return referenceDocument(null).revision(); }
    void retainResultReference(UUID match) {
        if (references.get(new net.methanium.veiled.network.view.reference.ReferenceKey(manager.roomEpoch(), match)) != null) lastReferenceMatchId = match;
    }
    void captureMatchReference(GameSession session) { referenceDocument(session); }
    public void requestReferences(ServerPlayer player, UUID epoch) {
        if (!manager.roomEpoch().equals(epoch)) return;
        publication.requestReferences(player);
    }
    void disconnected(UUID player) { publication.disconnected(player); }
    private List<GameManager.WaitingPlayerStatus> previousParticipants = List.of();
    private int previousParticipantCount = -1;
    WaitingConfigurationCoordinator(GameManager manager, HostedMapService hostedMaps) {
        this.manager = manager;
        this.hostedMaps = hostedMaps;
        this.commit = new WaitingConfigurationCommit(() -> manager.configStore, manager::requireWaiting,
            this::validateWaitingConfiguration, this::gameSettingsChanged, condition -> manager.server.managedBlock(condition),
            hostedMaps == null ? null : new WaitingConfigurationCommit.HostedCommit() {
                public java.util.concurrent.CompletableFuture<Void> commit(WaitingConfig candidate, UUID operation, String digest) {
                    return hostedMaps.commit(candidate, operation, digest);
                }
                public java.util.concurrent.CompletableFuture<Void> verify() { return hostedMaps.verifySnapshot(); }
            });
        this.projection = new SetupProjectionBuilder(new SetupProjectionBuilder.Inputs() {
            public net.methanium.veiled.game.content.ContentCatalog content() { return manager.content; }
            public RosterConfigurationValidator rosterValidator() { return manager.rosterConfigurationValidator; }
            public net.methanium.veiled.game.content.role.synergy.RoleSynergyValidator synergyValidator() { return manager.roleSynergyValidator; }
            public net.methanium.veiled.config.model.WaitingRosterConfigurationEditor rosterEditor() { return manager.rosterEditor; }
            public net.methanium.veiled.map.persistence.MapRepository maps() { return manager.maps; }
            public net.methanium.veiled.infrastructure.world.WorldState templateState(MapDefinition map) { return manager.worldHost.templateState(map); }
            public boolean hasCompiledAcoustics(MapDefinition map) { return manager.worldHost.hasCompiledAcoustics(map); }
            public net.methanium.veiled.config.presets.MatchPresetRepository matchPresets() { return manager.matchPresets; }
            public boolean installedSources() { return manager.installedSources(); }
            public MapDefinition matchMap(String id) { return manager.matchMapSources().matchMap(id); }
            public MapDefinition requireMatchMap(String id) { return manager.matchMapSources().requireMatchMap(id); }
            public java.util.Collection<MapDefinition> matchMaps() { return manager.matchMapSources().matchMaps(); }
            public void requireWaitingState() { manager.requireWaitingState(); }
            public List<UUID> waitingParticipants() { return manager.connections.waitingParticipants(); }
            public WaitingRoster.Snapshot waitingRosterSnapshot() { return manager.connections.waitingRosterSnapshot(); }
            public List<GameManager.WaitingPlayerStatus> waitingPlayerStatuses() { return manager.connections().waitingPlayerStatuses(); }
            public UUID roomEpoch() { return manager.roomEpoch(); }
            public long editorRevision() { return manager.roomPresence.editorRevision(); }
            public long rosterRevision() { return manager.roomPresence.rosterRevision(); }
            public AdministrationAvailability administrationAvailability() { return manager.setupAccess().administrationAvailability(null); }
            public GameStartCheck checkStart() { return manager.startup.checkStart(); }
        }, commit::config, commit::revision, this::validateWaitingConfiguration, this::resolveGameConfig);
        this.publication = new SetupPublicationScheduler(new SetupPublicationScheduler.Access() {
            public long tick() { return manager.server.getTickCount(); }
            public boolean waiting() { return manager.isWaitingOperational(); }
            public boolean activeMatch() { return manager.session() != null; }
            public boolean settingsAvailable() { return waitingConfig().mapId() != null && manager.matchMapSources().matchMap(waitingConfig().mapId()) != null; }
            public int waitingPlayerCount() { return manager.connections().waitingPlayerCount(); }
            public List<ServerPlayer> players() { return manager.server.getPlayerList().getPlayers(); }
            public boolean administrator(ServerPlayer player) { return manager.setupAccess().canOpenLobbySetup(player); }
            public void send(ServerPlayer player, net.minecraft.network.protocol.common.custom.CustomPacketPayload payload) { manager.packetSender.send(player, payload); }
            public SetupSnapshotPayload snapshot() { return setupSnapshot(SetupSnapshotPayload.PUSH); }
            public void prepareReferences() {
                referenceDocument(null);
                if (manager.session() != null) referenceDocument(manager.session());
            }
            public void sendReferences(ServerPlayer player) { publishBookReference(player); }
            public net.methanium.veiled.network.view.reference.BookReferenceView bookReference() { return bookReferenceView(); }
        });
    }

    void flushRoleSetupChanges() {
        if (!manager.isWaitingOperational()) return;
        long revisionBefore = projection.gameSettingsRevision();
        var participants = manager.connections().waitingPlayerStatuses();
        if (!participants.equals(previousParticipants)) {
            int count = (int) participants.stream().filter(GameManager.WaitingPlayerStatus::included).count();
            onParticipantCountChanged(previousParticipantCount, count);
            previousParticipants = participants;
            previousParticipantCount = count;
            publication.markRoleSetupDirty();
            invalidateSetupProjection();
        }
        if (!manager.isWaitingOperational() || !publication.takeRoleSetupDirty()) return;
        if (projection.gameSettingsRevision() == revisionBefore) gameSettingsChanged();
    }

    List<RoleSynergyIssue> roleSynergyIssues(RosterConfiguration configuration, int count) { return projection.roleSynergyIssues(configuration, count); }
    public RosterSetupView rosterSetupView() { return projection.rosterSetupView(); }
    public MatchSetupView matchSetupView() { return projection.matchSetupView(); }
    public GameSettingsView gameSettingsView() { return projection.gameSettingsView(); }
    public GameSettingsView gameSettingsView(WaitingConfig candidate, int count) { return projection.gameSettingsView(candidate, count); }
    SetupSnapshotPayload setupSnapshot(UUID requestId) { return projection.setupSnapshot(requestId); }
    net.methanium.veiled.infrastructure.world.WorldState mapWorldState(MapDefinition map) { return projection.mapWorldState(map); }
    public net.methanium.veiled.map.publication.MapCompatibilityReport analyzeMap(MapDefinition map, int count) { return projection.analyzeMap(map, count); }
    List<ValidationIssue> matchMapIssues(MapDefinition map, int count) { return projection.matchMapIssues(map, count); }

    public void setRoleEnabled(String roleId, boolean enabled) {
        manager.requireWaiting();
        commitRoster(manager.rosterEditor.setRoleEnabled(waitingConfig().roster(), roleId, enabled));
    }

    public void setRosterCounts(RosterCounts counts) {
        manager.requireWaiting();
        commitRoster(manager.rosterEditor.setCounts(waitingConfig().roster(), counts));
    }

    public void applyRolePoolOperation(RolePoolOperation operation) {
        manager.requireWaiting();
        WaitingRosterConfig next = switch (operation) {
            case ENABLE_ALL -> manager.rosterEditor.enableAll(waitingConfig().roster());
            case DISABLE_ALL -> manager.rosterEditor.disableAll(waitingConfig().roster());
        };
        commitRoster(next);
    }

    void commitRoster(WaitingRosterConfig roster) {
        commitWaitingConfig(waitingConfig().withRoster(roster));
    }

    long waitingConfigRevision() { return commit.revision(); }
    void initializeWaitingConfig(WaitingConfig config, long revision) { commit.initialize(config, revision); }
    public void adoptHostedSnapshot(net.methanium.veiled.server.hosting.HostedRoomStateStore.Snapshot snapshot) {
        commit.adopt(snapshot.config(), snapshot.configRevision());
    }

    java.util.concurrent.CompletableFuture<Void> commitWaitingConfig(WaitingConfig candidate) {
        var completion = commitWaitingConfig(candidate, null, null);
        completion.whenComplete((ignored, failure) -> {
            if (failure != null) net.methanium.veiled.Veiled.LOGGER.warn("Waiting configuration write failed; the previous configuration remains active", failure);
        });
        return completion;
    }

    java.util.concurrent.CompletableFuture<Void> commitWaitingConfig(WaitingConfig candidate, UUID operation, String digest) {
        return commit.commit(candidate, operation, digest);
    }

    boolean saving() { return commit.saving(); }
    void tickPersistence() { commit.tick(); }
    void closeStorage() { commit.close(); }
    void replaceWaitingConfigForTest(WaitingConfig candidate) { commit.replaceForTest(candidate); }

    RosterConfigurationValidator.Result validateRosterConfiguration(RosterConfiguration configuration, int playerCount) {
        return manager.rosterConfigurationValidator.validate(configuration, playerCount);
    }

    int minimumHitmanEligibleSlots(RosterConfiguration configuration, int playerCount) {
        return manager.rosterConfigurationValidator.minimumVillagerBurdenerSlots(configuration, playerCount);
    }

    public java.util.Set<String> configuredRoleIds() { return waitingConfig().roster().configuration().possibleRoleIds(); }

    net.methanium.veiled.network.view.reference.BookReferenceView bookReferenceView() {
        return bookReferenceView(manager.session());
    }

    private net.methanium.veiled.network.view.reference.BookReferenceView bookReferenceView(GameSession active) {
        var configuration = active == null ? waitingConfig().roster().configuration() : active.rosterConfiguration();
        var setupGuaranteed = active == null ? java.util.Set.<String>of()
            : java.util.Set.copyOf(active.setupPlan().publicHitmanContractRoleIds());
        var baseRules = active == null
            ? lobbyPublicRoleRules(configuration)
            : net.methanium.veiled.network.projection.reference.PublicRuleProjector.project(net.methanium.veiled.game.content.core.roles.policies.CoreRolePublicRules.resolve(active.matchParameters().roleRules()));
        int playerCount = active == null ? manager.connections.waitingParticipants().size()
            : configuration.publicCounts().total();
        var issues = active == null ? roleSynergyIssues(configuration, playerCount)
            : projection.cachedSynergyIssues(configuration, playerCount, new SetupProjectionBuilder.SynergyKey(
                configuration, playerCount, active.matchParameters().roleRules()));
        var publicRules = addPublicInteractions(baseRules, issues);
        var inputs = new BookInputs(active == null ? null : active.matchId().value(), configuration, setupGuaranteed, publicRules);
        if (inputs.equals(cachedBookInputs)) return cachedBookReference;
        cachedBookReference = net.methanium.veiled.network.projection.reference.BookReferenceProjector.project(
            cachedBookReference == null ? 0 : cachedBookReference.revision() + 1,
            manager.content, configuration, setupGuaranteed, publicRules, manager.rosterAnalysis);
        cachedBookInputs = inputs;
        return cachedBookReference;
    }

    static List<PublicRoleRuleView> addPublicInteractions(List<PublicRoleRuleView> base, List<RoleSynergyIssue> issues) {
        if (issues.stream().noneMatch(issue -> issue.mechanicId().equals("hunter_snitch")
                && issue.kind() == RoleSynergyKind.INTERACTION_RISK)) return base;
        var result = new ArrayList<>(base);
        result.add(new PublicRoleRuleView("hunter", "hunter_snitch",
            List.of(PublicRuleArgumentView.role("snitch", "snitch"))));
        return List.copyOf(result);
    }

    private List<net.methanium.veiled.network.view.reference.PublicRoleRuleView> lobbyPublicRoleRules(
            net.methanium.veiled.game.content.role.roster.model.RosterConfiguration roster) {
        if (waitingConfig().mapId() == null) return List.of(unresolvedPublicRoleRule("map_unselected"));
        try {
            GameConfig effective = GameConfigResolver.resolve(manager.matchMapSources().requireMatchMap(waitingConfig().mapId()).gameDefaults(),
                waitingConfig().gameOverrides());
            GameConfigValidator.validate(effective);
            var values = net.methanium.veiled.game.session.state.MatchParameters.resolveRoleRules(effective, roster);
            return net.methanium.veiled.network.projection.reference.PublicRuleProjector.project(net.methanium.veiled.game.content.core.roles.policies.CoreRolePublicRules.resolve(values));
        } catch (IllegalArgumentException | IllegalStateException invalidConfiguration) {
            return List.of(unresolvedPublicRoleRule("configuration_invalid"));
        }
    }

    private static net.methanium.veiled.network.view.reference.PublicRoleRuleView unresolvedPublicRoleRule(String ruleId) {
        return new net.methanium.veiled.network.view.reference.PublicRoleRuleView("", ruleId, List.of());
    }

    void publishBookReference() { publication.publishBookReference(); }
    void markBookReferenceDirty() { publication.markBookReferenceDirty(); }

    void publishBookReference(ServerPlayer player) {
        var active = manager.session();
        var waiting = referenceDocument(null);
        var match = active == null ? null : referenceDocument(active);
        manager.roomPresence.publish(player);
        manager.packetSender.send(player, new net.methanium.veiled.network.payload.documents.BookReferencePayload(waiting));
        if (match != null) manager.packetSender.send(player, new net.methanium.veiled.network.payload.documents.BookReferencePayload(match));
        if (lastReferenceMatchId != null && (active == null || !lastReferenceMatchId.equals(active.matchId().value()))) {
            var result = references.get(new net.methanium.veiled.network.view.reference.ReferenceKey(manager.roomEpoch(), lastReferenceMatchId));
            if (result != null) manager.packetSender.send(player, new net.methanium.veiled.network.payload.documents.BookReferencePayload(result));
        }
    }

    private net.methanium.veiled.network.view.reference.PublicReferenceDocument referenceDocument(GameSession active) {
        var scope = active == null ? net.methanium.veiled.network.payload.documents.BookReferencePayload.WAITING : active.matchId().value();
        net.methanium.veiled.network.view.reference.PublicMatchSettingsView settings = null;
        var issues = List.<String>of();
        if (active == null) {
            try { settings = net.methanium.veiled.network.projection.reference.PublicMatchSettingsProjector.project(scope, effectiveGameConfig()); }
            catch (IllegalArgumentException | IllegalStateException unresolved) { issues = List.of("letter.veiled.rules.unresolved"); }
        } else {
            settings = net.methanium.veiled.network.projection.reference.PublicMatchSettingsProjector.project(active);
            activeReferenceMatchId = scope;
        }
        var key = new net.methanium.veiled.network.view.reference.ReferenceKey(manager.roomEpoch(), scope);
        var document = references.project(key, bookReferenceView(active), settings, issues);
        var retained = new java.util.HashSet<net.methanium.veiled.network.view.reference.ReferenceKey>();
        retained.add(new net.methanium.veiled.network.view.reference.ReferenceKey(manager.roomEpoch(), net.methanium.veiled.network.payload.documents.BookReferencePayload.WAITING));
        retained.add(key);
        if (lastReferenceMatchId != null) retained.add(new net.methanium.veiled.network.view.reference.ReferenceKey(manager.roomEpoch(), lastReferenceMatchId));
        if (activeReferenceMatchId != null) retained.add(new net.methanium.veiled.network.view.reference.ReferenceKey(manager.roomEpoch(), activeReferenceMatchId));
        references.retain(retained);
        return document;
    }

    void publishLobbyPresence() { publication.publishLobbyPresence(); }

    public WaitingConfig waitingConfig() { return commit.config(); }

    public void selectMap(String id) {
        selectMap(id, false);
    }

    public void selectMap(String id, boolean clearOverrides) {
        manager.requireWaiting();
        if (manager.mapAdmin.hasActiveSessionFor(id)) throw VeiledOperationException.translated("error.veiled.map.select_blocked_while_editing");
        MapDefinition map = manager.matchMapSources().requireMatchMap(id);
        if (manager.mapStorage.conflicts(id, map.worldTemplateId())) throw new IllegalStateException("Map storage is busy");
        GameConfigOverrides next = clearOverrides ? GameConfigOverrides.none() : waitingConfig().gameOverrides();
        resolveGameConfig(map, next);
        WaitingConfig candidate = new WaitingConfig(id, waitingConfig().roster(), next);
        commitWaitingConfig(candidate);
    }

    public void applyPreset(String id, int targetPlayerCount) {
        manager.requireWaiting();
        WaitingRosterConfig roster;
        try {
            roster = manager.rosterEditor.applyPreset(id, targetPlayerCount);
        } catch (IllegalArgumentException failure) {
            throw VeiledOperationException.translated(
                "error.veiled.roster.preset_player_count_unsupported", id, targetPlayerCount);
        }
        commitRoster(roster);
    }

    public void applyPreset(String id) { applyPreset(id, manager.connections.waitingParticipants().size()); }

    public void applyMatchPreset(String id) { applyMatchPreset(manager.matchPresets.require(id)); }

    void applyMatchPreset(net.methanium.veiled.config.presets.MatchPreset preset) {
        manager.requireWaiting();
        var roster = manager.rosterEditor.applyPreset(preset.rosterPresetId(), manager.connections.waitingParticipants().size());
        String mapId = preset.mapId() == null ? waitingConfig().mapId() : preset.mapId();
        if (mapId != null && manager.mapAdmin.hasActiveSessionFor(mapId))
            throw VeiledOperationException.translated("error.veiled.map.select_blocked_while_editing");
        requireSelectedMapDefaultsStable();
        commitWaitingConfig(new WaitingConfig(mapId, roster, preset.gameOverrides()));
    }

    void onParticipantCountChanged(int previousCount, int newCount) {
        if (previousCount == newCount) return;
        if (saving() || hostedMaps != null && hostedMaps.blocked()) { rosterAdaptationPending = true; return; }
        adaptRoster(newCount);
    }

    private void adaptRoster(int newCount) {
        var roster = waitingConfig().roster();
        if (!roster.automaticallyAdapt() || roster.sourcePresetId() == null) return;
        var preset = manager.content.presets().get(roster.sourcePresetId());
        if (preset != null && preset.supports(newCount)) commitRoster(manager.rosterEditor.applyPreset(preset.id(), newCount));
    }

    public void reloadConfig() {
        commit.reload().thenRun(manager.matchPresets::reload);
    }

    public void saveConfig() { commit.save(); }

    public boolean hasRolesToEnable() {
        return manager.content.roles().keySet().stream().anyMatch(role -> !configuredRoleIds().contains(role));
    }

    public boolean hasRolesToDisable() {
        return !configuredRoleIds().isEmpty();
    }

    public boolean hasGameOverrides() {
        var overrides = waitingConfig().gameOverrides();
        return net.methanium.veiled.config.settings.GameSettingCatalog.all().stream()
            .anyMatch(key -> key.overrideValue(overrides) != null);
    }


    public GameConfig effectiveGameConfig() {
        if (waitingConfig().mapId() == null) throw new IllegalStateException("No map selected");
        return resolveGameConfig(manager.matchMapSources().requireMatchMap(waitingConfig().mapId()), waitingConfig().gameOverrides());
    }


    void gameSettingsChanged() {
        projection.gameSettingsChanged();
        publication.invalidateSetup();
        publication.markBookReferenceDirty();
    }

    public void invalidateSetupProjection() { publication.invalidateSetup(); projection.invalidate(); }
    boolean bookReferencePublicationDue(long tick) { return publication.bookReferencePublicationDue(tick); }
    void publishSetupBaseline(ServerPlayer player) { publication.publishSetupBaseline(player); }

    void publishPendingConfiguration(long tick) {
        if (!manager.isWaitingOperational()) return;
        if (rosterAdaptationPending && !saving() && (hostedMaps == null || !hostedMaps.blocked())) {
            rosterAdaptationPending = false;
            adaptRoster(manager.connections.waitingParticipants().size());
        }
        publication.publishPendingConfiguration(tick);
    }

    public GameConfig resolveGameConfig(MapDefinition map, GameConfigOverrides overrides) {
        if (map.kind() != net.methanium.veiled.map.model.MapKind.MATCH) throw new IllegalArgumentException("Match map required");
        GameConfig config = GameConfigResolver.resolve(map.gameDefaults(), overrides);
        GameConfigValidator.validate(config);
        return config;
    }

    void requireSelectedMapDefaultsStable() {
        String mapId = waitingConfig().mapId();
        if (mapId != null && manager.mapAdmin.hasActiveSessionFor(mapId)) {
            throw VeiledOperationException.translated("error.veiled.map.finish_edit_before_overrides");
        }
    }

    void validateWaitingConfiguration(WaitingConfig candidate) {
        ConfigValidator.validate(candidate);
        if (manager.installedSources() && !java.util.Objects.equals(manager.matchMapSources().hostedMapId(), candidate.mapId())) {
            throw VeiledOperationException.translated("error.veiled.setup.hosted_map_pinned");
        }
        if (candidate.mapId() != null) {
            MapDefinition map = manager.matchMapSources().matchMap(candidate.mapId());
            if (map != null) resolveGameConfig(map, candidate.gameOverrides());
            else if (!manager.installedSources()) manager.matchMapSources().requireMatchMap(candidate.mapId());
        }
        for (String roleId : candidate.roster().configuration().possibleRoleIds()) manager.content.role(roleId);
    }

    void validatePersistedWaitingConfiguration(WaitingConfig candidate) {
        ConfigValidator.validate(candidate);
        for (String roleId : candidate.roster().configuration().possibleRoleIds()) manager.content.role(roleId);
        if (candidate.mapId() == null) return;
        MapDefinition map = manager.matchMapSources().matchMap(candidate.mapId());
        if (map == null) {
            net.methanium.veiled.Veiled.LOGGER.warn(
                "Saved map selection '{}' is unavailable. The selection is being retained.", candidate.mapId());
            return;
        }
        try {
            resolveGameConfig(map, candidate.gameOverrides());
        } catch (RuntimeException failure) {
            net.methanium.veiled.Veiled.LOGGER.warn(
                "Selected map '{}' has invalid settings. The selection is being retained.", candidate.mapId(), failure);
        }
    }

    public void setGameOverride(GameSettingKey key, String raw) {
        applyGameOverrideChanges(List.of(new net.methanium.veiled.config.settings.GameSettingOverrideChange.Set(key, raw)));
    }

    public void setGameOverride(String id, String raw) {
        var next = net.methanium.veiled.config.settings.GameSettingCatalog.require(id).setOverride(waitingConfig().gameOverrides(), raw);
        saveGameOverrides(next);
    }

    public void applyGameOverrideChanges(List<net.methanium.veiled.config.settings.GameSettingOverrideChange> changes) {
        var definitions = changes.stream().map(change -> new net.methanium.veiled.network.payload.setup.settings.ApplyGameSettingOverridesPayload.Change(
            change.key().id(), change instanceof net.methanium.veiled.config.settings.GameSettingOverrideChange.Clear,
            change instanceof net.methanium.veiled.config.settings.GameSettingOverrideChange.Set set ? set.raw() : "")).toList();
        applyGameSettingChanges(definitions);
    }

    public void applyGameSettingChanges(List<net.methanium.veiled.network.payload.setup.settings.ApplyGameSettingOverridesPayload.Change> changes) {
        GameConfigOverrides next = waitingConfig().gameOverrides();
        var seen = new java.util.HashSet<String>();
        for (var change : changes) {
            if (!seen.add(change.setting())) throw new IllegalArgumentException("Duplicate setting change");
            var definition = net.methanium.veiled.config.settings.GameSettingCatalog.require(change.setting());
            next = change.clear() ? definition.clearOverride(next) : definition.setOverride(next, change.value());
        }
        saveGameOverrides(next);
    }

    public void clearGameOverride(GameSettingKey key) {
        applyGameOverrideChanges(List.of(new net.methanium.veiled.config.settings.GameSettingOverrideChange.Clear(key)));
    }

    public void clearGameOverride(String id) {
        var next = net.methanium.veiled.config.settings.GameSettingCatalog.require(id).clearOverride(waitingConfig().gameOverrides());
        saveGameOverrides(next);
    }

    private void saveGameOverrides(GameConfigOverrides next) {
        manager.requireWaiting();
        requireSelectedMapDefaultsStable();
        commitValidatedOverrides(next);
    }

    public void clearGameOverrides() {
        manager.requireWaiting();
        requireSelectedMapDefaultsStable();
        GameConfigOverrides next = GameConfigOverrides.none();
        commitValidatedOverrides(next);
    }

    private void commitValidatedOverrides(GameConfigOverrides next) {
        resolveGameConfig(manager.matchMapSources().requireMatchMap(waitingConfig().mapId()), next);
        WaitingConfig candidate = waitingConfig().withGameOverrides(next);
        commitWaitingConfig(candidate);
    }

    void markRoleSetupDirty() {
        if (manager.session() == null) {
            publication.markRoleSetupDirty();
            invalidateSetupProjection();
        }
    }
}
