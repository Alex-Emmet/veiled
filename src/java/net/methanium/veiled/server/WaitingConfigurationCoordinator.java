package net.methanium.veiled.server;

import java.util.ArrayList;
import java.util.List;
import java.util.HashMap;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import net.methanium.veiled.network.payload.setup.SetupSnapshotPayload;
import net.methanium.veiled.network.view.RosterSetupView;
import net.methanium.veiled.network.view.GameSettingsView;

import net.methanium.veiled.config.RosterPreset;
import net.methanium.veiled.config.WaitingRosterConfig;
import net.methanium.veiled.config.ConfigValidator;
import net.methanium.veiled.config.GameConfig;
import net.methanium.veiled.config.GameConfigOverrides;
import net.methanium.veiled.config.GameConfigOverridesEditor;
import net.methanium.veiled.config.GameConfigResolver;
import net.methanium.veiled.config.GameConfigValidator;
import net.methanium.veiled.config.GameSettingKey;
import net.methanium.veiled.config.WaitingConfig;
import net.methanium.veiled.game.GameSession;
import net.methanium.veiled.game.role.RosterConfiguration;
import net.methanium.veiled.game.role.RosterCounts;
import net.methanium.veiled.game.role.RosterConfigurationValidator;
import net.methanium.veiled.game.RoleRuleValues;
import net.methanium.veiled.game.MatchParameters;
import net.methanium.veiled.game.role.synergy.RoleSynergyIssue;
import net.methanium.veiled.game.role.synergy.RoleSynergyKind;
import net.methanium.veiled.network.view.PublicRoleRuleView;
import net.methanium.veiled.network.view.PublicRuleArgumentView;
import net.methanium.veiled.network.payload.setup.RolePoolOperation;
import net.methanium.veiled.map.MapDefinition;
import net.methanium.veiled.map.validation.ValidationIssue;
import net.methanium.veiled.map.validation.IssueSeverity;
import net.methanium.veiled.network.view.MatchSetupView;
import net.methanium.veiled.network.view.MatchSetupIssueView;
import net.methanium.veiled.network.view.MatchSetupMapView;
import net.methanium.veiled.network.view.MatchSetupRosterView;
import net.minecraft.server.level.ServerPlayer;


final class WaitingConfigurationCoordinator {
    private final GameManager manager;
    WaitingConfig waitingConfig;
    private final Map<SynergyKey, List<RoleSynergyIssue>> synergyCache = new java.util.LinkedHashMap<>(16, .75f, true);
    private long roleSetupRevision;
    private net.methanium.veiled.network.view.BookReferenceView cachedBookReference;
    private record BookInputs(UUID matchId, RosterConfiguration configuration, Set<String> setupGuaranteed, List<PublicRoleRuleView> rules) {}
    private net.methanium.veiled.network.view.BookReferenceView publishedBookReference;
    private final PublicReferenceProjector references = new PublicReferenceProjector();
    private UUID lastReferenceMatchId;
    private UUID activeReferenceMatchId;
    private final Map<UUID, Long> referenceRequests = new HashMap<>();
    UUID lastReferenceMatchId() { return lastReferenceMatchId; }
    long waitingReferenceRevision() { return referenceDocument(null).revision(); }
    void retainResultReference(UUID match) {
        if (references.get(new net.methanium.veiled.network.view.ReferenceKey(manager.roomEpoch(), match)) != null) lastReferenceMatchId = match;
    }
    void captureMatchReference(GameSession session) { referenceDocument(session); }
    void requestReferences(ServerPlayer player, UUID epoch) {
        if (!manager.roomEpoch().equals(epoch)) return;
        long tick = manager.server.getTickCount();
        if (tick - referenceRequests.getOrDefault(player.getUUID(), Long.MIN_VALUE / 2) < 20) return;
        referenceRequests.put(player.getUUID(), tick);
        publishBookReference(player);
    }
    void disconnected(UUID player) { referenceRequests.remove(player); }
    private long lastBookPublicationTick = Long.MIN_VALUE;
    private long referenceRetryAfter;
    private long lastRolePublicationTick = Long.MIN_VALUE;
    private long lastMatchPublicationTick = Long.MIN_VALUE;
    private long lastSettingsPublicationTick = Long.MIN_VALUE;
    private long publishedSettingsRevision = -1;
    private long setupSnapshotRevision;
    private long lastSnapshotPublicationTick = Long.MIN_VALUE;
    private long lastPublishedSnapshotRevision = -1;
    private int publishedLobbyPlayerCount = -1;
    private long lastLobbyPresenceTick = Long.MIN_VALUE;
    private long waitingConfigRevision;
    private boolean rosterAdaptationPending;
    private final net.methanium.veiled.world.WorldIoExecutor storage = new net.methanium.veiled.world.WorldIoExecutor("Veiled-Waiting-Storage", 1);
    private record PendingWrite(java.util.concurrent.CompletableFuture<WaitingConfig> io,
            java.util.concurrent.CompletableFuture<Void> completion) {}
    private PendingWrite pendingWrite;
    private record SetupSnapshotInputs(long configRevision, long editorRevision, long rosterRevision,
            MatchSetupView match, RosterSetupView roster, GameSettingsView settings,
            List<net.methanium.veiled.network.view.MatchPresetOptionView> presets, boolean presetLoadFailed) {}
    private SetupSnapshotInputs cachedSnapshotInputs;
    private long setupProjectionGeneration;
    private record PreparedSetupKey(long generation, long editor, long roster, Object availability,
            List<GameManager.WaitingPlayerStatus> participants, List<?> maps, List<?> presets, boolean presetLoadFailed, List<?> worldStates) {}
    private PreparedSetupKey preparedSetupKey;
    private SetupSnapshotPayload preparedSetup;
    private BookInputs cachedBookInputs;
    private record RoleSetupInputs(WaitingRosterConfig roster, int playerCount, RoleRuleValues rules, List<RoleSynergyIssue> synergy) {}
    private RoleSetupInputs cachedRoleSetupInputs;
    private net.methanium.veiled.network.view.RosterSetupView cachedRoleSetup;
    private net.methanium.veiled.network.view.RosterSetupView publishedRoleSetup;
    private long gameSettingsRevision;
    private long matchSetupRevision;
    private MatchSetupView cachedMatchSetup;
    private MatchSetupView publishedMatchSetup;
    private List<GameManager.WaitingPlayerStatus> previousParticipants = List.of();
    private int previousParticipantCount = -1;
    private boolean roleSetupDirty;
    private boolean waitingProjectionsDirty = true;
    private long lastWaitingProjectionTick = Long.MIN_VALUE;
    private record SynergyKey(RosterConfiguration configuration, int playerCount, RoleRuleValues rules) {}
    private record CompatibilityKey(MapDefinition map, int playerCount, GameConfig config,
            net.methanium.veiled.world.WorldState state) {}
    private record CachedCompatibility(CompatibilityKey key, net.methanium.veiled.map.MapCompatibilityReport report) {}
    private final Map<String, CachedCompatibility> compatibilityCache = new HashMap<>();

    WaitingConfigurationCoordinator(GameManager manager) { this.manager = manager; }

    void flushRoleSetupChanges() {
        if (!manager.isWaitingOperational()) return;
        long revisionBefore = gameSettingsRevision;
        var participants = manager.waitingPlayerStatuses();
        if (!participants.equals(previousParticipants)) {
            int count = (int) participants.stream().filter(GameManager.WaitingPlayerStatus::included).count();
            onParticipantCountChanged(previousParticipantCount, count);
            previousParticipants = participants;
            previousParticipantCount = count;
            roleSetupDirty = true;
            invalidateSetupProjection();
        }
        if (!roleSetupDirty || !manager.isWaitingOperational()) return;
        roleSetupDirty = false;
        if (gameSettingsRevision == revisionBefore) gameSettingsChanged();
    }

    void setRoleEnabled(String roleId, boolean enabled) {
        manager.requireWaiting();
        commitRoster(manager.rosterEditor.setRoleEnabled(waitingConfig.roster(), roleId, enabled));
    }

    void setRosterCounts(RosterCounts counts) {
        manager.requireWaiting();
        commitRoster(manager.rosterEditor.setCounts(waitingConfig.roster(), counts));
    }

    void applyRolePoolOperation(RolePoolOperation operation) {
        manager.requireWaiting();
        WaitingRosterConfig next = switch (operation) {
            case ENABLE_ALL -> manager.rosterEditor.enableAll(waitingConfig.roster());
            case DISABLE_ALL -> manager.rosterEditor.disableAll(waitingConfig.roster());
        };
        commitRoster(next);
    }

    void commitRoster(WaitingRosterConfig roster) {
        commitWaitingConfig(waitingConfig.withRoster(roster));
    }

    long waitingConfigRevision() { return waitingConfigRevision; }
    void restoreHostedRevision(long revision) { waitingConfigRevision = revision; }
    void adoptHostedSnapshot(net.methanium.veiled.server.hosting.HostedRoomStateStore.Snapshot snapshot) {
        waitingConfig = snapshot.config(); waitingConfigRevision = snapshot.configRevision(); gameSettingsChanged();
    }

    java.util.concurrent.CompletableFuture<Void> commitWaitingConfig(WaitingConfig candidate) {
        var completion = commitWaitingConfig(candidate, null, null);
        completion.whenComplete((ignored, failure) -> {
            if (failure != null) net.methanium.veiled.Veiled.LOGGER.warn("Waiting configuration write failed; the previous configuration remains active", failure);
        });
        return completion;
    }

    java.util.concurrent.CompletableFuture<Void> commitWaitingConfig(WaitingConfig candidate, UUID operation, String digest) {
        manager.requireWaiting();
        if (candidate.equals(waitingConfig)) return java.util.concurrent.CompletableFuture.completedFuture(null);
        validateWaitingConfiguration(candidate);
        if (manager.hostedMaps != null) return manager.hostedMaps.commit(candidate, operation, digest);
        var store = manager.configStore;
        return submitWaiting(() -> { store.saveWaiting(candidate); return candidate; });
    }

    private java.util.concurrent.CompletableFuture<Void> submitWaiting(java.util.concurrent.Callable<WaitingConfig> operation) {
        var io = storage.supply(operation);
        var completion = new java.util.concurrent.CompletableFuture<Void>();
        pendingWrite = new PendingWrite(io, completion);
        return completion;
    }

    boolean saving() { return pendingWrite != null; }

    void tickPersistence() {
        var pending = pendingWrite;
        if (pending == null || !pending.io().isDone()) return;
        pendingWrite = null;
        try {
            var candidate = pending.io().join();
            validateWaitingConfiguration(candidate);
            if (!candidate.equals(waitingConfig)) {
                waitingConfig = candidate; waitingConfigRevision++; gameSettingsChanged();
            }
            pending.completion().complete(null);
        } catch (RuntimeException failure) { pending.completion().completeExceptionally(failure); }
    }

    void closeStorage() {
        var drained = storage.drain();
        manager.server.managedBlock(drained::isDone);
        drained.join(); tickPersistence();
    }

    void replaceWaitingConfigForTest(WaitingConfig candidate) {
        waitingConfig = candidate;
        waitingConfigRevision++;
        gameSettingsChanged();
    }

    RosterConfigurationValidator.Result validateRosterConfiguration(RosterConfiguration configuration, int playerCount) {
        return manager.rosterConfigurationValidator.validate(configuration, playerCount);
    }

    int minimumHitmanEligibleSlots(RosterConfiguration configuration, int playerCount) {
        return manager.rosterConfigurationValidator.minimumVillagerBurdenerSlots(configuration, playerCount);
    }

    List<RoleSynergyIssue> roleSynergyIssues(RosterConfiguration configuration, int playerCount) {
        if (!validateRosterConfiguration(configuration, playerCount).valid()) return List.of();
        var key = new SynergyKey(configuration, playerCount, lobbyRoleRules(configuration));
        return cachedSynergyIssues(configuration, playerCount, key);
    }

    private RoleRuleValues lobbyRoleRules(RosterConfiguration configuration) {
        RoleRuleValues rules = null;
        if (waitingConfig.mapId() != null) {
            var map = manager.matchMap(waitingConfig.mapId());
            if (map != null && map.kind() == net.methanium.veiled.map.MapKind.MATCH) {
                var effective = GameConfigResolver.resolve(map.gameDefaults(), waitingConfig.gameOverrides());
                if (GameConfigValidator.issues(effective).isEmpty())
                    rules = MatchParameters.resolveRoleRules(effective, configuration);
            }
        }
        return rules;
    }

    private List<RoleSynergyIssue> cachedSynergyIssues(RosterConfiguration configuration, int playerCount, SynergyKey key) {
        var previous = synergyCache.get(key);
        if (previous != null) return previous;
        var result = manager.roleSynergyValidator.analyze(configuration, playerCount, key.rules());
        if (synergyCache.size() == 32) synergyCache.remove(synergyCache.keySet().iterator().next());
        synergyCache.put(key, result);
        return result;
    }

    net.methanium.veiled.network.view.RosterSetupView rosterSetupView() {
        manager.requireWaitingState();
        RosterConfiguration configuration = waitingConfig.roster().configuration();
        java.util.Set<String> selectedRoles = configuration.possibleRoleIds();
        int playerCount = manager.connections.waitingParticipants().size();
        var synergy = roleSynergyIssues(configuration, playerCount);
        var inputs = new RoleSetupInputs(waitingConfig.roster(), playerCount, lobbyRoleRules(configuration), synergy);
        if (inputs.equals(cachedRoleSetupInputs)) return cachedRoleSetup;
        var validation = validateRosterConfiguration(configuration, playerCount);
        List<net.methanium.veiled.network.view.RoleSetupIssueView> issues = validation.issues().stream()
            .map(issue -> new net.methanium.veiled.network.view.RoleSetupIssueView(
                net.methanium.veiled.network.view.RoleSetupIssueSeverity.ERROR, issue.code(), issue.arguments()))
            .collect(java.util.stream.Collectors.toCollection(ArrayList::new));
        synergy.forEach(warning -> issues.add(
            new net.methanium.veiled.network.view.RoleSetupIssueView(
                net.methanium.veiled.network.view.RoleSetupIssueSeverity.WARNING, warning.code(), warning.arguments())));
        issues.sort(java.util.Comparator.comparing((net.methanium.veiled.network.view.RoleSetupIssueView issue) ->
            issue.severity() != net.methanium.veiled.network.view.RoleSetupIssueSeverity.ERROR)
            .thenComparing(net.methanium.veiled.network.view.RoleSetupIssueView::code));
        List<net.methanium.veiled.network.view.RoleSetupArchetypeView> summaries = new ArrayList<>();
        for (var archetype : net.methanium.veiled.game.role.RoleArchetype.values()) {
            int candidates = (int) selectedRoles.stream().map(manager.content.roles()::get)
                .filter(role -> role != null && role.archetype() == archetype)
                .map(role -> net.methanium.veiled.game.role.RoleFamilies.publicRoleId(role.id())).distinct().count();
            summaries.add(new net.methanium.veiled.network.view.RoleSetupArchetypeView(
                archetype.name(), configuration.publicCounts().get(archetype), candidates));
        }
        List<net.methanium.veiled.network.view.RoleSetupEntryView> roles = manager.content.allRoles().stream()
            .filter(role -> !role.id().equals("goon_burdener"))
            .sorted(java.util.Comparator.comparing(net.methanium.veiled.game.role.RoleDefinition::archetype)
                .thenComparing(net.methanium.veiled.game.role.RoleDefinition::id))
            .map(role -> {
                var variants = role.id().equals("goon") ? net.methanium.veiled.game.role.RoleFamilies.GOON : java.util.Set.of(role.id());
                return new net.methanium.veiled.network.view.RoleSetupEntryView(
                    net.methanium.veiled.network.RoleViewProjector.project(role),
                    variants.stream().anyMatch(selectedRoles::contains),
                    variants.stream().allMatch(validation.impossibleRoles()::contains),
                    variants.stream().anyMatch(validation.guaranteedRoles()::contains));
            })
            .toList();
        List<net.methanium.veiled.network.view.RosterPresetOptionView> presets = manager.content.presets().values().stream()
            .sorted(java.util.Comparator.comparing(RosterPreset::id))
            .map(preset -> new net.methanium.veiled.network.view.RosterPresetOptionView(
                preset.id(), preset.supports(playerCount), preset.countsByPlayerCount().keySet().stream().sorted().toList())).toList();
        cachedRoleSetupInputs = inputs;
        cachedRoleSetup = new net.methanium.veiled.network.view.RosterSetupView(++roleSetupRevision,
            waitingConfig.roster().sourcePresetId(), playerCount, presets, summaries, roles, issues);
        return cachedRoleSetup;
    }

    java.util.Set<String> configuredRoleIds() { return waitingConfig.roster().configuration().possibleRoleIds(); }

    void publishRoleSetup() {
        var view = setupSnapshot(SetupSnapshotPayload.PUSH).rosterSetup();
        long tick = manager.server.getTickCount();
        if (view == publishedRoleSetup && !refreshDue(tick, lastRolePublicationTick)) return;
        var payload = new net.methanium.veiled.network.payload.setup.RosterSetupPayload(view, false);
        if (broadcast(payload, true)) publishedRoleSetup = view;
        lastRolePublicationTick = tick;
    }

    net.methanium.veiled.network.view.BookReferenceView bookReferenceView() {
        return bookReferenceView(manager.session());
    }

    private net.methanium.veiled.network.view.BookReferenceView bookReferenceView(GameSession active) {
        var configuration = active == null ? waitingConfig.roster().configuration() : active.rosterConfiguration();
        var setupGuaranteed = active == null ? java.util.Set.<String>of()
            : java.util.Set.copyOf(active.setupPlan().publicHitmanContractRoleIds());
        var baseRules = active == null
            ? lobbyPublicRoleRules(configuration)
            : net.methanium.veiled.game.core.CoreRolePublicRules.resolve(active.matchParameters().roleRules());
        int playerCount = active == null ? manager.connections.waitingParticipants().size()
            : configuration.publicCounts().total();
        var issues = active == null ? roleSynergyIssues(configuration, playerCount)
            : cachedSynergyIssues(configuration, playerCount, new SynergyKey(
                configuration, playerCount, active.matchParameters().roleRules()));
        var publicRules = addPublicInteractions(baseRules, issues);
        var inputs = new BookInputs(active == null ? null : active.matchId().value(), configuration, setupGuaranteed, publicRules);
        if (inputs.equals(cachedBookInputs)) return cachedBookReference;
        cachedBookReference = net.methanium.veiled.network.BookReferenceProjector.project(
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

    private List<net.methanium.veiled.network.view.PublicRoleRuleView> lobbyPublicRoleRules(
            net.methanium.veiled.game.role.RosterConfiguration roster) {
        if (waitingConfig.mapId() == null) return List.of(unresolvedPublicRoleRule("map_unselected"));
        try {
            GameConfig effective = GameConfigResolver.resolve(manager.requireMatchMap(waitingConfig.mapId()).gameDefaults(),
                waitingConfig.gameOverrides());
            GameConfigValidator.validate(effective);
            var values = net.methanium.veiled.game.MatchParameters.resolveRoleRules(effective, roster);
            return net.methanium.veiled.game.core.CoreRolePublicRules.resolve(values);
        } catch (IllegalArgumentException | IllegalStateException invalidConfiguration) {
            return List.of(unresolvedPublicRoleRule("configuration_invalid"));
        }
    }

    private static net.methanium.veiled.network.view.PublicRoleRuleView unresolvedPublicRoleRule(String ruleId) {
        return new net.methanium.veiled.network.view.PublicRoleRuleView("", ruleId, List.of());
    }

    void publishBookReference() {
        long tick = manager.server.getTickCount();
        if (tick < referenceRetryAfter) { waitingProjectionsDirty = true; return; }
        referenceDocument(null);
        if (manager.session() != null) referenceDocument(manager.session());
        boolean allSent = true;
        for (var player : manager.server.getPlayerList().getPlayers()) {
            try { publishBookReference(player); }
            catch (RuntimeException failure) {
                allSent = false;
                net.methanium.veiled.Veiled.LOGGER.warn("Reference delivery failed for {}", player.getUUID(), failure);
            }
        }
        publishedBookReference = allSent ? bookReferenceView() : null;
        if (!allSent) { referenceRetryAfter = tick + 20; waitingProjectionsDirty = true; }
        lastBookPublicationTick = tick;
    }

    void markBookReferenceDirty() { publishedBookReference = null; }

    void publishBookReference(ServerPlayer player) {
        var active = manager.session();
        var waiting = referenceDocument(null);
        var match = active == null ? null : referenceDocument(active);
        manager.roomPresence.publish(player);
        manager.packetSender.send(player, new net.methanium.veiled.network.payload.documents.BookReferencePayload(waiting));
        if (match != null) manager.packetSender.send(player, new net.methanium.veiled.network.payload.documents.BookReferencePayload(match));
        if (lastReferenceMatchId != null && (active == null || !lastReferenceMatchId.equals(active.matchId().value()))) {
            var result = references.get(new net.methanium.veiled.network.view.ReferenceKey(manager.roomEpoch(), lastReferenceMatchId));
            if (result != null) manager.packetSender.send(player, new net.methanium.veiled.network.payload.documents.BookReferencePayload(result));
        }
    }

    private net.methanium.veiled.network.view.PublicReferenceDocument referenceDocument(GameSession active) {
        var scope = active == null ? net.methanium.veiled.network.payload.documents.BookReferencePayload.WAITING : active.matchId().value();
        net.methanium.veiled.network.view.PublicMatchSettingsView settings = null;
        var issues = List.<String>of();
        if (active == null) {
            try { settings = net.methanium.veiled.network.PublicMatchSettingsProjector.project(scope, effectiveGameConfig()); }
            catch (IllegalArgumentException | IllegalStateException unresolved) { issues = List.of("letter.veiled.rules.unresolved"); }
        } else {
            settings = net.methanium.veiled.network.PublicMatchSettingsProjector.project(active);
            activeReferenceMatchId = scope;
        }
        var key = new net.methanium.veiled.network.view.ReferenceKey(manager.roomEpoch(), scope);
        var document = references.project(key, bookReferenceView(active), settings, issues);
        var retained = new java.util.HashSet<net.methanium.veiled.network.view.ReferenceKey>();
        retained.add(new net.methanium.veiled.network.view.ReferenceKey(manager.roomEpoch(), net.methanium.veiled.network.payload.documents.BookReferencePayload.WAITING));
        retained.add(key);
        if (lastReferenceMatchId != null) retained.add(new net.methanium.veiled.network.view.ReferenceKey(manager.roomEpoch(), lastReferenceMatchId));
        if (activeReferenceMatchId != null) retained.add(new net.methanium.veiled.network.view.ReferenceKey(manager.roomEpoch(), activeReferenceMatchId));
        references.retain(retained);
        return document;
    }

    void publishLobbyPresence() {
        int count = manager.waitingPlayerCount();
        long tick = manager.server.getTickCount();
        if (count == publishedLobbyPlayerCount && !refreshDue(tick, lastLobbyPresenceTick)) return;
        var payload = new net.methanium.veiled.network.payload.match.LobbyPresencePayload(count);
        if (broadcast(payload, false)) publishedLobbyPlayerCount = count;
        lastLobbyPresenceTick = tick;
    }

    WaitingConfig waitingConfig() { return waitingConfig; }

    void selectMap(String id) {
        selectMap(id, false);
    }

    void selectMap(String id, boolean clearOverrides) {
        manager.requireWaiting();
        if (manager.mapAdmin.hasActiveSessionFor(id)) throw VeiledOperationException.translated("error.veiled.map.select_blocked_while_editing");
        MapDefinition map = manager.requireMatchMap(id);
        if (manager.mapStorage.conflicts(id, map.worldTemplateId())) throw new IllegalStateException("Map storage is busy");
        GameConfigOverrides next = clearOverrides ? GameConfigOverrides.none() : waitingConfig.gameOverrides();
        resolveGameConfig(map, next);
        WaitingConfig candidate = new WaitingConfig(id, waitingConfig.roster(), next);
        commitWaitingConfig(candidate);
    }

    void applyPreset(String id, int targetPlayerCount) {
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

    void applyPreset(String id) { applyPreset(id, manager.connections.waitingParticipants().size()); }

    void applyMatchPreset(net.methanium.veiled.config.MatchPreset preset) {
        manager.requireWaiting();
        var roster = manager.rosterEditor.applyPreset(preset.rosterPresetId(), manager.connections.waitingParticipants().size());
        String mapId = preset.mapId() == null ? waitingConfig.mapId() : preset.mapId();
        if (mapId != null && manager.mapAdmin.hasActiveSessionFor(mapId))
            throw VeiledOperationException.translated("error.veiled.map.select_blocked_while_editing");
        requireSelectedMapDefaultsStable();
        commitWaitingConfig(new WaitingConfig(mapId, roster, preset.gameOverrides()));
    }

    void onParticipantCountChanged(int previousCount, int newCount) {
        if (previousCount == newCount) return;
        if (saving() || manager.hostedMaps != null && manager.hostedMaps.blocked()) { rosterAdaptationPending = true; return; }
        adaptRoster(newCount);
    }

    private void adaptRoster(int newCount) {
        var roster = waitingConfig.roster();
        if (!roster.automaticallyAdapt() || roster.sourcePresetId() == null) return;
        var preset = manager.content.presets().get(roster.sourcePresetId());
        if (preset != null && preset.supports(newCount)) commitRoster(manager.rosterEditor.applyPreset(preset.id(), newCount));
    }

    void reloadConfig() {
        manager.requireWaiting();
        if (manager.hostedMaps != null) {
            manager.hostedMaps.verifySnapshot().thenRun(manager.matchPresets::reload); return;
        }
        submitWaiting(manager.configStore::loadWaiting).thenRun(manager.matchPresets::reload);
    }

    void saveConfig() {
        manager.requireWaiting();
        validateWaitingConfiguration(waitingConfig);
        if (manager.hostedMaps != null) { manager.hostedMaps.verifySnapshot(); return; }
        var current = waitingConfig;
        var store = manager.configStore;
        submitWaiting(() -> { store.saveWaiting(current); return current; });
    }

    boolean hasRolesToEnable() {
        return manager.content.roles().keySet().stream().anyMatch(role -> !configuredRoleIds().contains(role));
    }

    boolean hasRolesToDisable() {
        return !configuredRoleIds().isEmpty();
    }

    boolean hasGameOverrides() {
        var overrides = waitingConfig.gameOverrides();
        return net.methanium.veiled.config.GameSettingCatalog.all().stream()
            .anyMatch(key -> key.overrideValue(overrides) != null);
    }

    net.methanium.veiled.world.WorldState mapWorldState(MapDefinition map) {
        if (net.methanium.veiled.map.MapDefinitionMigration.isLegacyWorldReference(map)) {
            return net.methanium.veiled.world.WorldState.UNAVAILABLE;
        }
        return manager.installedSources() ? net.methanium.veiled.world.WorldState.AVAILABLE : manager.worldHost.templateState(map);
    }

    net.methanium.veiled.map.MapCompatibilityReport analyzeMap(MapDefinition map, int playerCount) {
        return analyzeMap(map, playerCount, mapWorldState(map));
    }

    net.methanium.veiled.map.MapCompatibilityReport analyzeMap(
            MapDefinition map, int playerCount, net.methanium.veiled.world.WorldState state) {
        GameConfig config = resolveGameConfig(map, waitingConfig.gameOverrides());
        return cachedCompatibility(map, playerCount, config, state);
    }

    private net.methanium.veiled.map.MapCompatibilityReport cachedCompatibility(MapDefinition map, int playerCount,
            GameConfig config, net.methanium.veiled.world.WorldState state) {
        var key = new CompatibilityKey(map, playerCount, config, state);
        var previous = compatibilityCache.get(map.id());
        if (previous != null && previous.key().equals(key)) return previous.report();
        var report = manager.maps.analyzeCompatibility(map, playerCount, config, state);
        compatibilityCache.put(map.id(), new CachedCompatibility(key, report));
        return report;
    }

    GameConfig effectiveGameConfig() {
        if (waitingConfig.mapId() == null) throw new IllegalStateException("No map selected");
        return resolveGameConfig(manager.requireMatchMap(waitingConfig.mapId()), waitingConfig.gameOverrides());
    }

    net.methanium.veiled.network.view.GameSettingsView gameSettingsView() {
        return gameSettingsView(waitingConfig, manager.connections.waitingRosterSnapshot().participants().size());
    }

    net.methanium.veiled.network.view.GameSettingsView gameSettingsView(WaitingConfig candidate, int playerCount) {
        MapDefinition map = manager.requireMatchMap(candidate.mapId());
        GameConfig defaults = map.gameDefaults();
        GameConfigOverrides overrides = candidate.gameOverrides();
        GameConfig effective = GameConfigResolver.resolve(defaults, overrides);
        List<net.methanium.veiled.config.ConfigValidationIssue> issues = new ArrayList<>();
        var gameConfigIssues = GameConfigValidator.issues(effective);
        issues.addAll(gameConfigIssues);
        issues.addAll(net.methanium.veiled.config.MatchGameConfigValidator.issues(
            effective, candidate.roster().configuration(), playerCount));
        boolean hasInvalidGameConfig = !gameConfigIssues.isEmpty();
        java.util.Map<String, Object> resolvedRoleValues = hasInvalidGameConfig
            ? java.util.Map.of()
            : net.methanium.veiled.game.MatchParameters.resolveRoleRules(effective, candidate.roster().configuration()).values();
        List<net.methanium.veiled.network.view.GameSettingEntryView> entries =
            net.methanium.veiled.config.GameSettingCatalog.all().stream().map(key -> {
                Object override = key.overrideValue(overrides);
                Object effectiveValue = resolvedRoleValues.getOrDefault(key.id(), key.configuredValue(effective));
                return new net.methanium.veiled.network.view.GameSettingEntryView(key.id(),
                    key.format(key.configuredValue(defaults)), override == null ? null : key.format(override),
                    key.format(effectiveValue), key.type().name(),
                    key.inputValue(override != null ? override : key.configuredValue(effective)),
                    key.inputValue(key.configuredValue(defaults)));
            }).toList();
        return new net.methanium.veiled.network.view.GameSettingsView(gameSettingsRevision, map.id(), entries,
            issues.stream().map(issue -> new net.methanium.veiled.network.view.GameConfigIssueView(
                issue.code(), issue.settingId(), issue.arguments())).toList());
    }

    void gameSettingsChanged() {
        gameSettingsRevision++;
        invalidateSetupProjection();
        markBookReferenceDirty();
    }

    void invalidateSetupProjection() { waitingProjectionsDirty = true; setupProjectionGeneration++; }

    boolean bookReferencePublicationDue(long tick) {
        return tick >= referenceRetryAfter && (publishedBookReference == null || refreshDue(tick, lastBookPublicationTick));
    }

    SetupSnapshotPayload setupSnapshot(UUID requestId) {
        var maps = List.copyOf(manager.matchMaps());
        var key = new PreparedSetupKey(setupProjectionGeneration, manager.roomPresence.editorRevision(), manager.roomPresence.rosterRevision(),
            manager.administrationAvailability(null), List.copyOf(manager.waitingPlayerStatuses()), maps, List.copyOf(manager.matchPresets.all()),
            manager.matchPresets.hasLoadError(), maps.stream().map(this::mapWorldState).toList());
        if (preparedSetup == null || !key.equals(preparedSetupKey)) {
            preparedSetup = buildSetupSnapshot(SetupSnapshotPayload.PUSH);
            preparedSetupKey = key;
        }
        var source = preparedSetup;
        return new SetupSnapshotPayload(source.roomEpoch(), source.configRevision(), source.editorContextRevision(), source.rosterRevision(),
            requestId, source.revision(), source.matchSetup(), source.rosterSetup(), source.gameSettings(), source.matchPresets(), source.matchPresetLoadFailed());
    }

    private SetupSnapshotPayload buildSetupSnapshot(UUID requestId) {
        var match = matchSetupView();
        var roster = rosterSetupView();
        var settings = waitingConfig.mapId() != null && manager.matchMap(waitingConfig.mapId()) != null
            ? gameSettingsView() : null;
        int count = roster.playerCount();
        var presets = manager.matchPresets.all().stream()
            .map(preset -> projectMatchPreset(preset, count)).toList();
        boolean presetLoadFailed = manager.matchPresets.hasLoadError();
        var inputs = new SetupSnapshotInputs(waitingConfigRevision, manager.roomPresence.editorRevision(),
            manager.roomPresence.rosterRevision(), match, roster, settings, presets, presetLoadFailed);
        if (!inputs.equals(cachedSnapshotInputs)) {
            cachedSnapshotInputs = inputs;
            setupSnapshotRevision++;
        }
        return new SetupSnapshotPayload(manager.roomEpoch(), waitingConfigRevision, manager.roomPresence.editorRevision(),
            manager.roomPresence.rosterRevision(), requestId, setupSnapshotRevision, match, roster, settings, presets,
            presetLoadFailed);
    }

    private net.methanium.veiled.network.view.MatchPresetOptionView projectMatchPreset(
            net.methanium.veiled.config.MatchPreset preset, int playerCount) {
        var rosterPreset = manager.content.presets().get(preset.rosterPresetId());
        boolean supportsCount = rosterPreset != null && rosterPreset.supports(playerCount);
        if (!supportsCount) return invalidPresetView(preset,
            "error.veiled.roster.preset_player_count_unsupported", false);

        String targetMapId = preset.mapId() == null ? waitingConfig.mapId() : preset.mapId();
        if (targetMapId == null) return invalidPresetView(preset, "error.veiled.setup.no_map_selected", true);
        MapDefinition targetMap = manager.matchMap(targetMapId);
        if (targetMap == null) return invalidPresetView(preset, "error.veiled.map.not_found", true);

        try {
            WaitingRosterConfig roster = manager.rosterEditor.applyPreset(preset.rosterPresetId(), playerCount);
            WaitingConfig candidate = new WaitingConfig(targetMapId, roster, preset.gameOverrides());
            validateWaitingConfiguration(candidate);
            GameConfig proposed = resolveGameConfig(targetMap, preset.gameOverrides());
            var compatibility = manager.maps.analyzeCompatibility(targetMap, playerCount, proposed, mapWorldState(targetMap));
            if (!compatibility.compatible())
                return invalidPresetView(preset, "error.veiled.match_preset.invalid", true);

            MapDefinition currentMap = waitingConfig.mapId() == null ? null : manager.matchMap(waitingConfig.mapId());
            GameConfig current = currentMap == null ? null : resolveGameConfig(currentMap, waitingConfig.gameOverrides());
            var proposedRoleValues = net.methanium.veiled.game.MatchParameters.resolveRoleRules(
                proposed, roster.configuration()).values();
            var currentRoleValues = current == null ? Map.<String, Object>of()
                : net.methanium.veiled.game.MatchParameters.resolveRoleRules(
                    current, waitingConfig.roster().configuration()).values();
            var changes = new ArrayList<net.methanium.veiled.network.view.MatchPresetSettingDifferenceView>();
            if (current != null) {
                for (var setting : net.methanium.veiled.config.GameSettingCatalog.all()) {
                    Object before = currentRoleValues.getOrDefault(setting.id(), setting.configuredValue(current));
                    Object after = proposedRoleValues.getOrDefault(setting.id(), setting.configuredValue(proposed));
                    if (!java.util.Objects.equals(before, after)) changes.add(
                        new net.methanium.veiled.network.view.MatchPresetSettingDifferenceView(
                            setting.id(), setting.format(before), setting.format(after)));
                }
            }
            return new net.methanium.veiled.network.view.MatchPresetOptionView(preset.id(),
                preset.rosterPresetId(), preset.mapId(), true, true, "", List.copyOf(changes));
        } catch (RuntimeException failure) {
            return invalidPresetView(preset, "error.veiled.match_preset.invalid", true);
        }
    }

    private static net.methanium.veiled.network.view.MatchPresetOptionView invalidPresetView(
            net.methanium.veiled.config.MatchPreset preset, String errorKey, boolean supportsCount) {
        return new net.methanium.veiled.network.view.MatchPresetOptionView(preset.id(),
            preset.rosterPresetId(), preset.mapId(), supportsCount, false, errorKey, List.of());
    }

    private static boolean refreshDue(long tick, long previous) {
        return previous == Long.MIN_VALUE || tick - previous >= 100L;
    }

    private boolean broadcast(net.minecraft.network.protocol.common.custom.CustomPacketPayload payload, boolean administratorsOnly) {
        boolean allSent = true;
        for (var player : manager.server.getPlayerList().getPlayers()) {
            if (administratorsOnly && !manager.canOpenLobbySetup(player)) continue;
            try { manager.packetSender.send(player, payload); }
            catch (RuntimeException failure) {
                allSent = false;
                net.methanium.veiled.Veiled.LOGGER.warn("Could not send {} to {}", payload.type().id(), player.getUUID(), failure);
            }
        }
        return allSent;
    }

    void publishCompleteSetupSnapshot(long tick) {
        var snapshot = setupSnapshot(SetupSnapshotPayload.PUSH);
        if (snapshot.revision() == lastPublishedSnapshotRevision && !refreshDue(tick, lastSnapshotPublicationTick)) return;
        if (broadcast(snapshot, true)) lastPublishedSnapshotRevision = snapshot.revision();
        lastSnapshotPublicationTick = tick;
    }

    void publishSetupBaseline(net.minecraft.server.level.ServerPlayer player) {
        if (!manager.canOpenLobbySetup(player)) return;
        manager.packetSender.send(player, setupSnapshot(SetupSnapshotPayload.PUSH));
    }

    private void publishGameSettings(long tick) {
        if (waitingConfig.mapId() == null || manager.matchMap(waitingConfig.mapId()) == null) return;
        var view = setupSnapshot(SetupSnapshotPayload.PUSH).gameSettings();
        if (view.revision() == publishedSettingsRevision && !refreshDue(tick, lastSettingsPublicationTick)) return;
        if (broadcast(new net.methanium.veiled.network.payload.setup.GameSettingsPayload(view, false), true))
            publishedSettingsRevision = view.revision();
        lastSettingsPublicationTick = tick;
    }

    void publishPendingConfiguration(long tick) {
        if (!manager.isWaitingOperational()) return;
        if (rosterAdaptationPending && !saving() && (manager.hostedMaps == null || !manager.hostedMaps.blocked())) {
            rosterAdaptationPending = false;
            adaptRoster(manager.connections.waitingParticipants().size());
        }
        boolean periodicRefresh = refreshDue(tick, lastWaitingProjectionTick);
        if (!waitingProjectionsDirty && !periodicRefresh) return;
        waitingProjectionsDirty = false;
        lastWaitingProjectionTick = tick;
        publishProjection("lobby-presence", this::publishLobbyPresence);
        publishProjection("role-setup", this::publishRoleSetup);
        publishProjection("game-settings", () -> publishGameSettings(tick));
        publishProjection("match-setup", this::publishMatchSetup);
        publishProjection("complete-setup", () -> publishCompleteSetupSnapshot(tick));
        publishProjection("book-reference", this::publishBookReference);
    }

    private void publishProjection(String name, Runnable publish) {
        try { publish.run(); }
        catch (RuntimeException failure) {
            waitingProjectionsDirty = true;
            net.methanium.veiled.Veiled.LOGGER.warn("Waiting configuration publication failed: {}", name, failure);
        }
    }

    List<ValidationIssue> matchMapIssues(MapDefinition map, int playerCount) {
        if (map.kind() != net.methanium.veiled.map.MapKind.MATCH) {
            return List.of(new ValidationIssue(IssueSeverity.ERROR, "map.kind.match_required", "mapId"));
        }
        if (net.methanium.veiled.map.MapDefinitionMigration.isLegacyWorldReference(map)) {
            return List.of(new ValidationIssue(IssueSeverity.ERROR, "map.world.legacy", "worldTemplateId",
                List.of(map.id(), map.worldTemplateId())));
        }
        List<ValidationIssue> issues = new ArrayList<>();
        // Invalid effective values must be reported, rather than aborting projection of every map option.
        GameConfig effective = GameConfigResolver.resolve(map.gameDefaults(), waitingConfig.gameOverrides());
        issues.addAll(cachedCompatibility(map, playerCount, effective, mapWorldState(map)).validation().issues());
        if (!manager.installedSources() && !manager.worldHost.hasCompiledAcoustics(map)) issues.add(new ValidationIssue(
            IssueSeverity.ERROR, "map.acoustic.missing", "map", List.of(map.id(), Long.toString(map.artifactRevision()))));
        return List.copyOf(issues);
    }

    /*
     * Resolves automatic role rules (0 = derived from the roster) for settings display.
     */
    private java.util.Map<String, Object> resolvedRoleValues(GameConfig effective) {
        return net.methanium.veiled.game.MatchParameters.resolveRoleRules(effective,
            waitingConfig.roster().configuration()).values();
    }

    static MatchSetupIssueView projectIssue(ValidationIssue issue) {
        return new MatchSetupIssueView(issue.severity(), issue.code(), issue.path(), destination(issue), issue.arguments());
    }

    private static net.methanium.veiled.network.view.SetupIssueDestination destination(ValidationIssue issue) {
        var path = issue.path();
        if (path.equals("roster")) return net.methanium.veiled.network.view.SetupIssueDestination.ROLES;
        if (path.equals("players")) return net.methanium.veiled.network.view.SetupIssueDestination.PARTICIPANTS;
        if (path.equals("presetId")) return net.methanium.veiled.network.view.SetupIssueDestination.PRESET_SELECTION;
        if (path.equals("mapId") || issue.code().equals("map.capacity.players"))
            return net.methanium.veiled.network.view.SetupIssueDestination.MAP_SELECTION;
        if (path.equals("runtime")) return net.methanium.veiled.network.view.SetupIssueDestination.RUNTIME;
        if (net.methanium.veiled.config.GameSettingCatalog.all().stream().anyMatch(key -> key.id().equals(path)))
            return net.methanium.veiled.network.view.SetupIssueDestination.GAME_SETTING;
        if (issue.code().startsWith("map.")) return net.methanium.veiled.network.view.SetupIssueDestination.MAP_MAINTENANCE;
        return net.methanium.veiled.network.view.SetupIssueDestination.NONE;
    }

    MatchSetupView matchSetupView() {
        var candidate = buildMatchSetupView(matchSetupRevision);
        if (candidate.equals(cachedMatchSetup)) return cachedMatchSetup;
        cachedMatchSetup = candidate.withRevision(++matchSetupRevision);
        return cachedMatchSetup;
    }

    private MatchSetupView buildMatchSetupView(long revision) {
        compatibilityCache.keySet().removeIf(id -> manager.matchMap(id) == null);
        int playerCount = manager.connections.waitingParticipants().size();
        var roster = waitingConfig.roster().configuration();
        var counts = roster.publicCounts();
        var summary = new MatchSetupRosterView(waitingConfig.roster().sourcePresetId(), playerCount,
            counts.villagers(), counts.burdeners(), counts.accomplices(), counts.instigators(), counts.neutrals(),
            roster.possibleRoleIds().size(), validateRosterConfiguration(roster, playerCount).issues().isEmpty());
        var maps = manager.matchMaps().stream()
            .filter(map -> map.kind() == net.methanium.veiled.map.MapKind.MATCH)
            .sorted(java.util.Comparator.comparing(MapDefinition::displayName, String.CASE_INSENSITIVE_ORDER))
            .map(map -> {
                var issues = matchMapIssues(map, playerCount);
                return new MatchSetupMapView(map.id(), map.displayName(), map.playerSlots().size(),
                    map.executionPositions().size(), issues.stream().noneMatch(issue -> issue.severity() == IssueSeverity.ERROR),
                    issues.stream().map(WaitingConfigurationCoordinator::projectIssue).toList());
            }).toList();
        int total = 0, timing = 0, rules = 0, advanced = 0, role = 0;
        for (var key : net.methanium.veiled.config.GameSettingCatalog.all()) {
            if (key.overrideValue(waitingConfig.gameOverrides()) == null) continue;
            total++;
            switch (key.section()) {
                case TIMING -> timing++;
                case MATCH_RULES -> rules++;
                case MOVEMENT, PRESENTATION, PROMPTS, VOICE -> advanced++;
                case ROLE -> role++;
            }
        }
        var participants = manager.waitingPlayerStatuses().stream().map(player ->
            new net.methanium.veiled.network.view.LobbyParticipantView(player.playerId(), player.name(),
                player.state(), player.online(), player.included())).toList();
        var selectedMap = waitingConfig.mapId() == null ? null : manager.matchMap(waitingConfig.mapId());
        var defaultLocator = selectedMap == null ? net.methanium.veiled.config.LocatorBarMode.DOTS
            : selectedMap.gameDefaults().locatorBarMode();
        var locatorOverride = waitingConfig.gameOverrides().locatorBarMode();
        return new MatchSetupView(revision, summary, waitingConfig.mapId(), total, timing, rules, advanced, role, participants,
            maps, manager.startup.checkStart().issues().stream().map(WaitingConfigurationCoordinator::projectIssue).toList(),
            locatorOverride == null ? defaultLocator : locatorOverride, defaultLocator, locatorOverride != null);
    }

    void publishMatchSetup() {
        if (manager.session() != null) return;
        var view = setupSnapshot(SetupSnapshotPayload.PUSH).matchSetup();
        long tick = manager.server.getTickCount();
        if (view == publishedMatchSetup && !refreshDue(tick, lastMatchPublicationTick)) return;
        var payload = new net.methanium.veiled.network.payload.setup.MatchSetupPayload(view, false);
        if (broadcast(payload, true)) publishedMatchSetup = view;
        lastMatchPublicationTick = tick;
    }

    GameConfig resolveGameConfig(MapDefinition map, GameConfigOverrides overrides) {
        if (map.kind() != net.methanium.veiled.map.MapKind.MATCH) throw new IllegalArgumentException("Match map required");
        GameConfig config = GameConfigResolver.resolve(map.gameDefaults(), overrides);
        GameConfigValidator.validate(config);
        return config;
    }

    void requireSelectedMapDefaultsStable() {
        String mapId = waitingConfig.mapId();
        if (mapId != null && manager.mapAdmin.hasActiveSessionFor(mapId)) {
            throw VeiledOperationException.translated("error.veiled.map.finish_edit_before_overrides");
        }
    }

    void validateWaitingConfiguration(WaitingConfig candidate) {
        ConfigValidator.validate(candidate);
        if (manager.installedSources() && !java.util.Objects.equals(manager.hostedMapId(), candidate.mapId())) {
            throw VeiledOperationException.translated("error.veiled.setup.hosted_map_pinned");
        }
        if (candidate.mapId() != null) {
            MapDefinition map = manager.matchMap(candidate.mapId());
            if (map != null) resolveGameConfig(map, candidate.gameOverrides());
            else if (!manager.installedSources()) manager.requireMatchMap(candidate.mapId());
        }
        for (String roleId : candidate.roster().configuration().possibleRoleIds()) manager.content.role(roleId);
    }

    void validatePersistedWaitingConfiguration(WaitingConfig candidate) {
        ConfigValidator.validate(candidate);
        for (String roleId : candidate.roster().configuration().possibleRoleIds()) manager.content.role(roleId);
        if (candidate.mapId() == null) return;
        MapDefinition map = manager.matchMap(candidate.mapId());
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

    void setGameOverride(GameSettingKey key, String raw) {
        applyGameOverrideChanges(List.of(new net.methanium.veiled.config.GameSettingOverrideChange.Set(key, raw)));
    }

    void setGameOverride(String id, String raw) {
        var next = net.methanium.veiled.config.GameSettingCatalog.require(id).setOverride(waitingConfig.gameOverrides(), raw);
        saveGameOverrides(next);
    }

    void applyGameOverrideChanges(List<net.methanium.veiled.config.GameSettingOverrideChange> changes) {
        var definitions = changes.stream().map(change -> new net.methanium.veiled.network.payload.setup.ApplyGameSettingOverridesPayload.Change(
            change.key().id(), change instanceof net.methanium.veiled.config.GameSettingOverrideChange.Clear,
            change instanceof net.methanium.veiled.config.GameSettingOverrideChange.Set set ? set.raw() : "")).toList();
        applyGameSettingChanges(definitions);
    }

    void applyGameSettingChanges(List<net.methanium.veiled.network.payload.setup.ApplyGameSettingOverridesPayload.Change> changes) {
        GameConfigOverrides next = waitingConfig.gameOverrides();
        var seen = new java.util.HashSet<String>();
        for (var change : changes) {
            if (!seen.add(change.setting())) throw new IllegalArgumentException("Duplicate setting change");
            var definition = net.methanium.veiled.config.GameSettingCatalog.require(change.setting());
            next = change.clear() ? definition.clearOverride(next) : definition.setOverride(next, change.value());
        }
        saveGameOverrides(next);
    }

    void clearGameOverride(GameSettingKey key) {
        applyGameOverrideChanges(List.of(new net.methanium.veiled.config.GameSettingOverrideChange.Clear(key)));
    }

    void clearGameOverride(String id) {
        var next = net.methanium.veiled.config.GameSettingCatalog.require(id).clearOverride(waitingConfig.gameOverrides());
        saveGameOverrides(next);
    }

    private void saveGameOverrides(GameConfigOverrides next) {
        manager.requireWaiting();
        requireSelectedMapDefaultsStable();
        resolveGameConfig(manager.requireMatchMap(waitingConfig.mapId()), next);
        WaitingConfig candidate = waitingConfig.withGameOverrides(next);
        commitWaitingConfig(candidate);
    }

    void clearGameOverrides() {
        manager.requireWaiting();
        requireSelectedMapDefaultsStable();
        GameConfigOverrides next = GameConfigOverrides.none();
        resolveGameConfig(manager.requireMatchMap(waitingConfig.mapId()), next);
        WaitingConfig candidate = waitingConfig.withGameOverrides(next);
        commitWaitingConfig(candidate);
    }

    void markRoleSetupDirty() {
        if (manager.session() == null) {
            roleSetupDirty = true;
            invalidateSetupProjection();
        }
    }
}
