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
import net.methanium.veiled.config.persistence.DedicatedWaitingConfigStore;
import net.methanium.veiled.config.persistence.WaitingConfigurationDocument;
import net.methanium.veiled.infrastructure.persistence.AtomicDocumentStore.Snapshot;
import net.methanium.veiled.game.session.state.GameSession;
import net.methanium.veiled.game.content.role.roster.model.RosterConfiguration;
import net.methanium.veiled.game.content.role.roster.model.RosterCounts;
import net.methanium.veiled.game.content.role.roster.search.RosterConfigurationValidator;
import net.methanium.veiled.game.session.state.MatchParameters;
import net.methanium.veiled.game.content.role.synergy.RoleSynergyIssue;
import net.methanium.veiled.game.content.role.synergy.RoleSynergyKind;
import net.methanium.veiled.network.view.reference.PublicRoleRuleView;
import net.methanium.veiled.network.projection.reference.BookReferenceProjector;
import net.methanium.veiled.network.view.reference.PublicRuleArgumentView;
import net.methanium.veiled.network.payload.setup.roster.RolePoolOperation;
import net.methanium.veiled.map.model.MapDefinition;
import net.methanium.veiled.map.validation.ValidationIssue;
import net.methanium.veiled.network.view.setup.room.MatchSetupView;
import net.minecraft.server.level.ServerPlayer;


public final class WaitingConfigurationCoordinator {
    record Content(net.methanium.veiled.game.content.ContentCatalog catalog,
            net.methanium.veiled.game.content.role.roster.search.RosterConfigurationValidator validator,
            net.methanium.veiled.game.content.role.synergy.RoleSynergyValidator synergy,
            net.methanium.veiled.config.model.WaitingRosterConfigurationEditor editor,
            net.methanium.veiled.game.content.role.roster.search.RosterAnalysisService analysis,
            net.methanium.veiled.map.persistence.MapRepository maps,
            net.methanium.veiled.infrastructure.world.api.TemplateWorlds worlds,
            java.util.function.Predicate<MapDefinition> compiledAcoustics,
            net.methanium.veiled.config.presets.MatchPresetRepository presets,
            net.methanium.veiled.server.runtime.MatchMapSourceAccess sources) {}
    record Room(net.minecraft.server.MinecraftServer server, Runnable requireWaiting, Runnable requireWaitingState,
            java.util.function.BooleanSupplier waiting, java.util.function.Supplier<GameSession> session,
            boolean hosted, WaitingRoomCoordinator presence, PlayerConnectionCoordinator connections,
            SetupAvailabilityService availability, MatchStartupCoordinator startup,
            net.methanium.veiled.map.authoring.MapAdministrationService editors,
            net.methanium.veiled.map.persistence.MapStorageCoordinator storage,
            net.methanium.veiled.server.presentation.MatchPacketSender packets) {}
    private Content content;
    private Room room;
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
        if (references.get(new net.methanium.veiled.network.view.reference.ReferenceKey(this.room.presence().epoch(), match)) != null) lastReferenceMatchId = match;
    }
    void captureMatchReference(GameSession session) { referenceDocument(session); }
    public void requestReferences(ServerPlayer player, UUID epoch) {
        if (!this.room.presence().epoch().equals(epoch)) return;
        publication.requestReferences(player);
    }
    void disconnected(UUID player) { publication.disconnected(player); }
    private List<net.methanium.veiled.server.PlayerConnectionCoordinator.WaitingPlayerStatus> previousParticipants = List.of();
    private int previousParticipantCount = -1;
    WaitingConfigurationCoordinator(DedicatedWaitingConfigStore store, Runnable requireWaiting, Runnable requireWaitingState,
            net.minecraft.server.MinecraftServer server, HostedMapService hostedMaps) {
        this.hostedMaps = hostedMaps;
        this.commit = new WaitingConfigurationCommit(store, requireWaiting, requireWaitingState,
            this::validateWaitingConfiguration, this::validatePersistedWaitingConfiguration, this::gameSettingsChanged,
            server::managedBlock,
            hostedMaps == null ? null : new WaitingConfigurationCommit.HostedCommit() {
                public java.util.concurrent.CompletableFuture<Void> commit(WaitingConfig candidate, UUID operation, String digest) {
                    return hostedMaps.commit(candidate, operation, digest);
                }
                public java.util.concurrent.CompletableFuture<Void> verify() { return hostedMaps.verifySnapshot(); }
            });
        this.projection = new SetupProjectionBuilder(new SetupProjectionBuilder.Inputs() {
            public net.methanium.veiled.game.content.ContentCatalog content() { return WaitingConfigurationCoordinator.this.content.catalog(); }
            public RosterConfigurationValidator rosterValidator() { return WaitingConfigurationCoordinator.this.content.validator(); }
            public net.methanium.veiled.game.content.role.synergy.RoleSynergyValidator synergyValidator() { return WaitingConfigurationCoordinator.this.content.synergy(); }
            public net.methanium.veiled.config.model.WaitingRosterConfigurationEditor rosterEditor() { return WaitingConfigurationCoordinator.this.content.editor(); }
            public net.methanium.veiled.map.persistence.MapRepository maps() { return WaitingConfigurationCoordinator.this.content.maps(); }
            public net.methanium.veiled.infrastructure.world.WorldState templateState(MapDefinition map) { return WaitingConfigurationCoordinator.this.content.worlds().templateState(map); }
            public boolean hasCompiledAcoustics(MapDefinition map) { return WaitingConfigurationCoordinator.this.content.compiledAcoustics().test(map); }
            public net.methanium.veiled.config.presets.MatchPresetRepository matchPresets() { return WaitingConfigurationCoordinator.this.content.presets(); }
            public boolean installedSources() { return WaitingConfigurationCoordinator.this.room.hosted(); }
            public MapDefinition matchMap(String id) { return WaitingConfigurationCoordinator.this.content.sources().matchMap(id); }
            public MapDefinition requireMatchMap(String id) { return WaitingConfigurationCoordinator.this.content.sources().requireMatchMap(id); }
            public java.util.Collection<MapDefinition> matchMaps() { return WaitingConfigurationCoordinator.this.content.sources().matchMaps(); }
            public void requireWaitingState() { WaitingConfigurationCoordinator.this.room.requireWaitingState().run(); }
            public List<UUID> waitingParticipants() { return WaitingConfigurationCoordinator.this.room.connections().waitingParticipants(); }
            public WaitingRoster.Snapshot waitingRosterSnapshot() { return WaitingConfigurationCoordinator.this.room.connections().waitingRosterSnapshot(); }
            public List<net.methanium.veiled.server.PlayerConnectionCoordinator.WaitingPlayerStatus> waitingPlayerStatuses() { return WaitingConfigurationCoordinator.this.room.connections().waitingPlayerStatuses(); }
            public UUID roomEpoch() { return WaitingConfigurationCoordinator.this.room.presence().epoch(); }
            public long editorRevision() { return WaitingConfigurationCoordinator.this.room.presence().editorRevision(); }
            public long rosterRevision() { return WaitingConfigurationCoordinator.this.room.presence().rosterRevision(); }
            public AdministrationAvailability administrationAvailability() { return WaitingConfigurationCoordinator.this.room.availability().administrationAvailability(null); }
            public List<ValidationIssue> startIssues() {
                var room = WaitingConfigurationCoordinator.this.room;
                var issues = room.availability().startAssessment();
                if (issues.stream().noneMatch(issue -> issue.code().startsWith("room.tutorial."))) return issues;
                var affected = room.connections().affectedTutorialParticipants();
                return issues.stream().map(issue -> {
                    var names = affected.get(issue.code());
                    return names == null ? issue : new ValidationIssue(issue.severity(), issue.code() + ".named",
                        issue.path(), names);
                }).toList();
            }
        }, commit::config, commit::revision, this::validateWaitingConfiguration, this::resolveGameConfig);
        this.publication = new SetupPublicationScheduler(new SetupPublicationScheduler.Access() {
            public long tick() { return WaitingConfigurationCoordinator.this.room.server().getTickCount(); }
            public boolean waiting() { return WaitingConfigurationCoordinator.this.room.waiting().getAsBoolean(); }
            public boolean activeMatch() { return WaitingConfigurationCoordinator.this.room.session().get() != null; }
            public boolean settingsAvailable() { return waitingConfig().mapId() != null && WaitingConfigurationCoordinator.this.content.sources().matchMap(waitingConfig().mapId()) != null; }
            public int waitingPlayerCount() { return WaitingConfigurationCoordinator.this.room.connections().waitingPlayerCount(); }
            public List<ServerPlayer> players() { return WaitingConfigurationCoordinator.this.room.server().getPlayerList().getPlayers(); }
            public boolean administrator(ServerPlayer player) { return WaitingConfigurationCoordinator.this.room.availability().canOpenLobbySetup(player); }
            public void send(ServerPlayer player, net.minecraft.network.protocol.common.custom.CustomPacketPayload payload) { WaitingConfigurationCoordinator.this.room.packets().send(player, payload); }
            public SetupSnapshotPayload snapshot() { return setupSnapshot(SetupSnapshotPayload.PUSH); }
            public void prepareReferences() {
                referenceDocument(null);
                if (WaitingConfigurationCoordinator.this.room.session().get() != null) referenceDocument(WaitingConfigurationCoordinator.this.room.session().get());
            }
            public void sendReferences(ServerPlayer player) { publishBookReference(player); }
            public net.methanium.veiled.network.view.reference.BookReferenceView bookReference() { return bookReferenceView(); }
        });
    }

    void bind(Content content, Room room) {
        if (this.content != null || this.room != null) throw new IllegalStateException("Configuration inputs already bound");
        this.content = java.util.Objects.requireNonNull(content);
        this.room = java.util.Objects.requireNonNull(room);
    }

    void flushRoleSetupChanges() {
        if (!this.room.waiting().getAsBoolean()) return;
        long revisionBefore = projection.gameSettingsRevision();
        var participants = this.room.connections().waitingPlayerStatuses();
        if (!participants.equals(previousParticipants) && this.room.connections().participationEvidenceReady()) {
            int count = (int) participants.stream().filter(net.methanium.veiled.server.PlayerConnectionCoordinator.WaitingPlayerStatus::included).count();
            onParticipantCountChanged(previousParticipantCount, count);
            previousParticipants = participants;
            previousParticipantCount = count;
            publication.markRoleSetupDirty();
            invalidateSetupProjection();
        }
        if (!this.room.waiting().getAsBoolean() || !publication.takeRoleSetupDirty()) return;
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
        this.room.requireWaiting().run();
        commitRoster(this.content.editor().setRoleEnabled(waitingConfig().roster(), roleId, enabled));
    }

    public void setRosterCounts(RosterCounts counts) {
        this.room.requireWaiting().run();
        commitRoster(this.content.editor().setCounts(waitingConfig().roster(), counts));
    }

    public void applyRolePoolOperation(RolePoolOperation operation) {
        this.room.requireWaiting().run();
        WaitingRosterConfig next = switch (operation) {
            case ENABLE_ALL -> this.content.editor().enableAll(waitingConfig().roster());
            case DISABLE_ALL -> this.content.editor().disableAll(waitingConfig().roster());
        };
        commitRoster(next);
    }

    void commitRoster(WaitingRosterConfig roster) {
        commitWaitingConfig(waitingConfig().withRoster(roster));
    }

    long waitingConfigRevision() { return commit.revision(); }
    void initializeWaitingConfig(java.util.Optional<Snapshot<WaitingConfigurationDocument>> dedicated) {
        if (hostedMaps != null) {
            var snapshot = hostedMaps.snapshot();
            validatePersistedWaitingConfiguration(snapshot.config());
            commit.initializeHosted(snapshot.config(), snapshot.configRevision());
        } else {
            dedicated.ifPresent(snapshot -> validatePersistedWaitingConfiguration(snapshot.value().config()));
            commit.initialize(dedicated);
        }
    }

    java.util.Optional<WaitingConfigurationDocument> persistedOperation(UUID operationId) {
        return commit.persistedOperation(operationId);
    }

    private long invalidatedHostedRevision = Long.MIN_VALUE;

    public void adoptHostedSnapshot(net.methanium.veiled.server.hosting.HostedRoomStateStore.Snapshot snapshot) {
        commit.adoptHosted(snapshot.config(), snapshot.configRevision());
    }

    public void invalidateHostedSnapshot(long revision) {
        if (invalidatedHostedRevision == revision) return;
        gameSettingsChanged();
        invalidatedHostedRevision = revision;
    }

    java.util.concurrent.CompletableFuture<Void> commitWaitingConfig(WaitingConfig candidate) {
        var completion = commitWaitingConfig(candidate, null, null);
        completion.whenComplete((ignored, failure) -> {
            if (failure != null) net.methanium.veiled.Veiled.LOGGER.warn("Waiting configuration write failed", failure);
        });
        return completion;
    }

    java.util.concurrent.CompletableFuture<Void> commitWaitingConfig(WaitingConfig candidate, UUID operation, String digest) {
        return commit.commit(candidate, operation, digest);
    }

    boolean saving() { return commit.saving(); }
    boolean blocked() { return commit.blocked(); }
    boolean uncertain() { return commit.uncertain(); }
    void tickPersistence() { commit.tick(); }
    void closeStorage() { commit.close(); }

    java.util.concurrent.CompletableFuture<Void> beginStorageShutdown() { return commit.beginClose(); }

    void finishStorageShutdown() { commit.tick(); }
    void replaceWaitingConfigForTest(WaitingConfig candidate) { commit.replaceForTest(candidate); }

    void restoreWaitingConfigForTest(WaitingConfig candidate, java.util.Optional<Snapshot<WaitingConfigurationDocument>> persisted) {
        commit.restoreForTest(candidate, persisted);
    }

    RosterConfigurationValidator.Result validateRosterConfiguration(RosterConfiguration configuration, int playerCount) {
        return this.content.validator().validate(configuration, playerCount);
    }

    int minimumHitmanEligibleSlots(RosterConfiguration configuration, int playerCount) {
        return this.content.validator().minimumVillagerBurdenerSlots(configuration, playerCount);
    }

    public java.util.Set<String> configuredRoleIds() { return waitingConfig().roster().configuration().possibleRoleIds(); }

    net.methanium.veiled.network.view.reference.BookReferenceView bookReferenceView() {
        return bookReferenceView(this.room.session().get());
    }

    private net.methanium.veiled.network.view.reference.BookReferenceView bookReferenceView(GameSession active) {
        var configuration = active == null ? waitingConfig().roster().configuration() : active.rosterConfiguration();
        var setupGuaranteed = active == null ? java.util.Set.<String>of()
            : java.util.Set.copyOf(active.setupPlan().publicHitmanContractRoleIds());
        var publicRules = active == null
            ? candidatePublicRules(waitingConfig(), projection.candidateRosterAnalysis(
                waitingConfig(), this.room.connections().waitingParticipants().size()).synergy())
            : matchPublicRules(active, configuration);
        var inputs = new BookInputs(active == null ? null : active.matchId().value(), configuration, setupGuaranteed, publicRules);
        if (inputs.equals(cachedBookInputs)) return cachedBookReference;
        long revision = cachedBookReference == null ? 0 : cachedBookReference.revision() + 1;
        cachedBookReference = active == null
            ? BookReferenceProjector.project(revision, this.content.catalog(), configuration, setupGuaranteed,
                publicRules, this.content.analysis())
            : BookReferenceProjector.project(revision, active.publicRoster(), setupGuaranteed, publicRules);
        cachedBookInputs = inputs;
        return cachedBookReference;
    }

    private List<PublicRoleRuleView> matchPublicRules(GameSession active, RosterConfiguration configuration) {
        var rules = active.matchParameters().roleRules();
        int count = configuration.publicCounts().total();
        return addPublicInteractions(publicRules(rules), projection.cachedSynergyIssues(
            configuration, count, rules));
    }

    private static List<PublicRoleRuleView> publicRules(net.methanium.veiled.game.session.state.RoleRuleValues rules) {
        return net.methanium.veiled.network.projection.reference.PublicRuleProjector.project(
            net.methanium.veiled.game.content.core.roles.policies.CoreRolePublicRules.resolve(rules));
    }

    SetupProjectionBuilder.CandidateRosterAnalysis candidateRosterAnalysis(WaitingConfig candidate, int count) {
        return projection.candidateRosterAnalysis(candidate, count);
    }

    List<PublicRoleRuleView> candidatePublicRules(WaitingConfig candidate, List<RoleSynergyIssue> synergy) {
        return addPublicInteractions(lobbyPublicRoleRules(candidate), synergy);
    }

    static List<PublicRoleRuleView> addPublicInteractions(List<PublicRoleRuleView> base, List<RoleSynergyIssue> issues) {
        if (issues.stream().noneMatch(issue -> issue.mechanicId().equals("hunter_snitch")
                && issue.kind() == RoleSynergyKind.INTERACTION_RISK)) return base;
        var result = new ArrayList<>(base);
        result.add(new PublicRoleRuleView("hunter", "hunter_snitch",
            List.of(PublicRuleArgumentView.role("snitch", "snitch"))));
        return List.copyOf(result);
    }

    private List<PublicRoleRuleView> lobbyPublicRoleRules(WaitingConfig candidate) {
        if (candidate.mapId() == null) return List.of(unresolvedPublicRoleRule("map_unselected"));
        try {
            var effective = resolveGameConfig(this.content.sources().requireMatchMap(candidate.mapId()), candidate.gameOverrides());
            return publicRules(net.methanium.veiled.game.session.state.MatchParameters.resolveRoleRules(
                effective, candidate.roster().configuration()));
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
        var active = this.room.session().get();
        var waiting = referenceDocument(null);
        var match = active == null ? null : referenceDocument(active);
        this.room.presence().publish(player);
        this.room.packets().send(player, new net.methanium.veiled.network.payload.documents.BookReferencePayload(waiting));
        if (match != null) this.room.packets().send(player, new net.methanium.veiled.network.payload.documents.BookReferencePayload(match));
        if (lastReferenceMatchId != null && (active == null || !lastReferenceMatchId.equals(active.matchId().value()))) {
            var result = references.get(new net.methanium.veiled.network.view.reference.ReferenceKey(this.room.presence().epoch(), lastReferenceMatchId));
            if (result != null) this.room.packets().send(player, new net.methanium.veiled.network.payload.documents.BookReferencePayload(result));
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
        var key = new net.methanium.veiled.network.view.reference.ReferenceKey(this.room.presence().epoch(), scope);
        var document = references.project(key, bookReferenceView(active), settings, issues);
        var retained = new java.util.HashSet<net.methanium.veiled.network.view.reference.ReferenceKey>();
        retained.add(new net.methanium.veiled.network.view.reference.ReferenceKey(this.room.presence().epoch(), net.methanium.veiled.network.payload.documents.BookReferencePayload.WAITING));
        retained.add(key);
        if (lastReferenceMatchId != null) retained.add(new net.methanium.veiled.network.view.reference.ReferenceKey(this.room.presence().epoch(), lastReferenceMatchId));
        if (activeReferenceMatchId != null) retained.add(new net.methanium.veiled.network.view.reference.ReferenceKey(this.room.presence().epoch(), activeReferenceMatchId));
        references.retain(retained);
        return document;
    }

    void publishLobbyPresence() { publication.publishLobbyPresence(); }

    public WaitingConfig waitingConfig() { return commit.config(); }

    public void selectMap(String id) {
        selectMap(id, false);
    }

    public void selectMap(String id, boolean clearOverrides) {
        this.room.requireWaiting().run();
        if (this.room.editors().hasActiveSessionFor(id)) throw VeiledOperationException.translated("error.veiled.map.select_blocked_while_editing");
        MapDefinition map = this.content.sources().requireMatchMap(id);
        if (this.room.storage().conflicts(id, map.worldTemplateId())) throw new IllegalStateException("Map storage is busy");
        GameConfigOverrides next = clearOverrides ? GameConfigOverrides.none() : waitingConfig().gameOverrides();
        resolveGameConfig(map, next);
        WaitingConfig candidate = new WaitingConfig(id, waitingConfig().roster(), next);
        commitWaitingConfig(candidate);
    }

    public void applyPreset(String id, int targetPlayerCount) {
        this.room.requireWaiting().run();
        WaitingRosterConfig roster;
        try {
            roster = this.content.editor().applyPreset(id, targetPlayerCount);
        } catch (IllegalArgumentException failure) {
            throw VeiledOperationException.translated(
                "error.veiled.roster.preset_player_count_unsupported", id, targetPlayerCount);
        }
        commitRoster(roster);
    }

    public void applyPreset(String id) {
        this.room.connections().requireParticipationEvidence();
        applyPreset(id, this.room.connections().waitingParticipants().size());
    }

    public void applyMatchPreset(String id) { applyMatchPreset(this.content.presets().require(id)); }

    void applyMatchPreset(net.methanium.veiled.config.presets.MatchPreset preset) {
        this.room.requireWaiting().run();
        this.room.connections().requireParticipationEvidence();
        var roster = this.content.editor().applyPreset(preset.rosterPresetId(), this.room.connections().waitingParticipants().size());
        String mapId = preset.mapId() == null ? waitingConfig().mapId() : preset.mapId();
        if (mapId != null && this.room.editors().hasActiveSessionFor(mapId))
            throw VeiledOperationException.translated("error.veiled.map.select_blocked_while_editing");
        requireSelectedMapDefaultsStable();
        commitWaitingConfig(new WaitingConfig(mapId, roster, preset.gameOverrides()));
    }

    void onParticipantCountChanged(int previousCount, int newCount) {
        if (previousCount == newCount || !this.room.connections().participationEvidenceReady()) return;
        if (saving() || hostedMaps != null && hostedMaps.blocked()) { rosterAdaptationPending = true; return; }
        adaptRoster(newCount);
    }

    private void adaptRoster(int newCount) {
        var roster = waitingConfig().roster();
        if (!roster.automaticallyAdapt() || roster.sourcePresetId() == null) return;
        var preset = this.content.catalog().presets().get(roster.sourcePresetId());
        if (preset != null && preset.supports(newCount)) commitRoster(this.content.editor().applyPreset(preset.id(), newCount));
    }

    public java.util.concurrent.CompletableFuture<Void> reloadConfig() {
        return commit.reload().thenRun(this.content.presets()::reload);
    }

    public java.util.concurrent.CompletableFuture<Void> saveConfig() { return commit.save(); }

    public java.util.concurrent.CompletableFuture<Void> reconcileConfig() { return commit.reconcile(); }

    public boolean hasRolesToEnable() {
        return this.content.catalog().roles().keySet().stream().anyMatch(role -> !configuredRoleIds().contains(role));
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
        return resolveGameConfig(this.content.sources().requireMatchMap(waitingConfig().mapId()), waitingConfig().gameOverrides());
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
        if (!this.room.waiting().getAsBoolean()) return;
        if (rosterAdaptationPending && this.room.connections().participationEvidenceReady() && !blocked() && (hostedMaps == null || !hostedMaps.blocked())) {
            rosterAdaptationPending = false;
            adaptRoster(this.room.connections().waitingParticipants().size());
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
        if (mapId != null && this.room.editors().hasActiveSessionFor(mapId)) {
            throw VeiledOperationException.translated("error.veiled.map.finish_edit_before_overrides");
        }
    }

    void validateWaitingConfiguration(WaitingConfig candidate) {
        ConfigValidator.validate(candidate);
        if (this.room.hosted() && !java.util.Objects.equals(this.content.sources().hostedMapId(), candidate.mapId())) {
            throw VeiledOperationException.translated("error.veiled.setup.hosted_map_pinned");
        }
        if (candidate.mapId() != null) {
            MapDefinition map = this.content.sources().matchMap(candidate.mapId());
            if (map != null) resolveGameConfig(map, candidate.gameOverrides());
            else if (!this.room.hosted()) this.content.sources().requireMatchMap(candidate.mapId());
        }
        for (String roleId : candidate.roster().configuration().possibleRoleIds()) this.content.catalog().role(roleId);
    }

    void validatePersistedWaitingConfiguration(WaitingConfig candidate) {
        ConfigValidator.validate(candidate);
        for (String roleId : candidate.roster().configuration().possibleRoleIds()) this.content.catalog().role(roleId);
        if (candidate.mapId() == null) return;
        MapDefinition map = this.content.sources().matchMap(candidate.mapId());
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
        this.room.requireWaiting().run();
        requireSelectedMapDefaultsStable();
        commitValidatedOverrides(next);
    }

    public void clearGameOverrides() {
        this.room.requireWaiting().run();
        requireSelectedMapDefaultsStable();
        GameConfigOverrides next = GameConfigOverrides.none();
        commitValidatedOverrides(next);
    }

    private void commitValidatedOverrides(GameConfigOverrides next) {
        resolveGameConfig(this.content.sources().requireMatchMap(waitingConfig().mapId()), next);
        WaitingConfig candidate = waitingConfig().withGameOverrides(next);
        commitWaitingConfig(candidate);
    }

    void markRoleSetupDirty() {
        if (this.room.session().get() == null) {
            publication.markRoleSetupDirty();
            invalidateSetupProjection();
        }
    }
}
