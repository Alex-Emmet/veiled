package net.methanium.veiled.server;

import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import java.util.IdentityHashMap;
import java.util.HashMap;
import java.util.HashSet;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.CompletableFuture;

import net.fabricmc.fabric.api.networking.v1.ServerPlayNetworking;
import net.methanium.veiled.config.RosterPreset;
import net.methanium.veiled.config.WaitingRosterConfig;
import net.methanium.veiled.config.WaitingRosterConfigurationEditor;
import net.methanium.veiled.config.ConfigStore;
import net.methanium.veiled.config.ConfigValidator;
import net.methanium.veiled.config.GameConfig;
import net.methanium.veiled.config.GameConfigOverrides;
import net.methanium.veiled.config.GameConfigOverridesEditor;
import net.methanium.veiled.config.GameConfigResolver;
import net.methanium.veiled.config.GameConfigValidator;
import net.methanium.veiled.config.GameSettingKey;
import net.methanium.veiled.config.WaitingConfig;
import net.methanium.veiled.debug.MatchAuditStore;
import net.methanium.veiled.game.GameSession;
import net.methanium.veiled.game.ShutdownProgress;
import net.methanium.veiled.game.MatchId;
import net.methanium.veiled.game.ContentCatalog;
import net.methanium.veiled.game.GameState;
import net.methanium.veiled.game.ability.AbilityTarget;
import net.methanium.veiled.game.meeting.HandState;
import net.methanium.veiled.game.player.GamePlayer;
import net.methanium.veiled.game.role.RoleRoster;
import net.methanium.veiled.game.role.RosterConfiguration;
import net.methanium.veiled.game.role.RosterCounts;
import net.methanium.veiled.game.role.RosterAllocator;
import net.methanium.veiled.game.role.RosterConfigurationValidator;
import net.methanium.veiled.game.role.RosterPlanner;
import net.methanium.veiled.network.payload.RolePoolOperation;
import net.methanium.veiled.server.match.MinecraftPresentation;
import net.methanium.veiled.command.CommandTreeSync;
import net.methanium.veiled.map.MapAdministrationService;
import net.methanium.veiled.map.MapDefinition;
import net.methanium.veiled.map.MapEditorService;
import net.methanium.veiled.map.EditorRuntimeRegistry;
import net.methanium.veiled.map.MapEditorWorldController;
import net.methanium.veiled.map.MapRepository;
import net.methanium.veiled.map.MapRevisionCommitter;
import net.methanium.veiled.map.MapSaveRecovery;
import net.methanium.veiled.map.MapSaveTransactionStore;
import net.methanium.veiled.map.MapStore;
import net.methanium.veiled.map.MapValidationService;
import net.methanium.veiled.map.validation.IssueSeverity;
import net.methanium.veiled.map.validation.ValidationIssue;
import net.methanium.veiled.map.RuntimeMap;
import net.methanium.veiled.world.MinecraftDynamicDimensionBackend;
import net.methanium.veiled.world.MinecraftWorldHost;
import net.methanium.veiled.world.RuntimeDimensionIds;
import net.methanium.veiled.world.WorldConfigStore;
import net.methanium.veiled.world.WorldHost;
import net.methanium.veiled.world.WorldLocation;
import net.methanium.veiled.world.WorldTemplateStore;
import net.methanium.veiled.network.payload.HandStatePayload;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.level.GameType;

public final class GameManager {
    private final MinecraftServer server;
    private final CommandTreeSync commandTreeSync;
    private final CommandVisibilityTracker commandVisibilityTracker = new CommandVisibilityTracker();
    private WaitingConfig waitingConfig;
    private final HandStateService hands = new HandStateService();
    private final WaitingRosterStore waitingRosterStore;
    private final WaitingRoster waitingRoster;
    private final MapRepository maps;
    private final MapAdministrationService mapAdmin;
    private final MapEditorWorldController editorWorlds;
    private final WorldHost worldHost;
    private final GameSessionFactory sessions;
    private final ContentCatalog content;
    private final RosterPlanner rosterPlanner;
    private final RosterAllocator rosterAllocator;
    private final RosterConfigurationValidator rosterConfigurationValidator;
    private final WaitingRosterConfigurationEditor rosterEditor;
    private final java.util.Map<ValidationKey, RosterConfigurationValidator.Result> validationCache = new java.util.HashMap<>();
    private ActiveMatch activeMatch;
    private PendingFailedStartCleanup pendingFailedStartCleanup;
    private PendingMatchStart pendingMatchStart;
    private boolean cancelPendingMatchStart;
    private long roleSetupRevision;
    private long gameSettingsRevision;
    private boolean roleSetupDirty;
    private final java.util.Map<UUID, RuntimeMap> mapPreviews = new java.util.HashMap<>();
    private final Map<UUID, PendingPreview> pendingPreviews = new HashMap<>();
    private final Set<UUID> cancelledPreviews = new HashSet<>();
    private final Map<String, RuntimeMap> deferredPreviewCleanup = new HashMap<>();
    private final Map<UUID, Long> pendingConnections = new HashMap<>();
    private final Set<UUID> pendingHandDownBroadcasts = new HashSet<>();
    private final java.util.Map<GameSession, AncillaryShutdownRetry> pendingAncillaryShutdowns =
        new IdentityHashMap<>();

    private int finishRetryFailures;
    private long finishRetryNotBeforeTick;

    private static final class AncillaryShutdownRetry {
        private final long queuedAtTick;
        private int failures;
        private long nextAttemptTick;
        private long lastLogTick;
        private String lastFailure;

        private AncillaryShutdownRetry(long queuedAtTick) {
            this.queuedAtTick = queuedAtTick;
            this.nextAttemptTick = queuedAtTick + RetryPolicy.ANCILLARY_INITIAL_TICKS;
        }
    }

    private static final class PendingFailedStartCleanup {
        private final MatchId matchId;
        private final GameSession session;
        private final RuntimeMap runtimeMap;
        private final long queuedAtTick;
        private int failures;
        private long nextAttemptTick;
        private long lastLogTick;
        private String lastFailure;

        private PendingFailedStartCleanup(MatchId matchId, GameSession session, RuntimeMap runtimeMap,
                long queuedAtTick) {
            this.matchId = matchId;
            this.session = session;
            this.runtimeMap = runtimeMap;
            this.queuedAtTick = queuedAtTick;
            this.nextAttemptTick = queuedAtTick + RetryPolicy.FAILED_START_INITIAL_TICKS;
        }
    }

    private record FailedStartCleanupAttempt(boolean complete, RuntimeException failure) {}
    public record FailedStartCleanupStatus(MatchId matchId, String runtimeId, int failures,
            long queuedTicks, long nextRetryTicks, String lastFailure) {}
    public record AncillaryCleanupStatus(MatchId matchId, int failures, long queuedTicks,
            long nextRetryTicks, List<String> pendingSteps, String lastFailure) {}

    private record ActiveMatch(GameSession session, RuntimeMap runtimeMap) {}
    private record PendingMatchStart(MatchId matchId, GameSession session, RuntimeMap runtime,
            CompletableFuture<Void> ready) {}
    private record PendingPreview(RuntimeMap runtime, CompletableFuture<Void> ready) {}
    private record ValidationKey(RosterCounts counts, int playerCount, List<String> roleIds) {}

    private static final int INVENTORY_SWEEP_INTERVAL = 20;

    public GameManager(MinecraftServer server, ServerNextTickQueue nextTick) {
        this.server = server;
        commandTreeSync = new CommandTreeSync(server);
        waitingRosterStore = WaitingRosterStore.defaultStore();
        waitingRoster = waitingRosterStore.load();
        MinecraftPresentation.clearStaleMatchTeam(server);
        boolean hasPersistedWaitingConfig = ConfigStore.waitingConfigExists();
        WaitingConfig loadedWaiting = ConfigStore.loadWaitingConfig();
        MapValidationService validation = new MapValidationService();
        content = ContentCatalog.fromRegistries();
        rosterEditor = new WaitingRosterConfigurationEditor(content);
        rosterPlanner = new RosterPlanner(content);
        rosterAllocator = new RosterAllocator(content, rosterPlanner);
        rosterConfigurationValidator = new RosterConfigurationValidator(content, rosterPlanner);
        maps = new MapRepository(new MapStore(net.fabricmc.loader.api.FabricLoader.getInstance()
            .getConfigDir().resolve("veiled").resolve("maps"), validation), validation);
        if (hasPersistedWaitingConfig) validateWaitingConfiguration(loadedWaiting);
        waitingConfig = loadedWaiting;
        var worldConfig = WorldConfigStore.load(net.fabricmc.loader.api.FabricLoader.getInstance()
            .getConfigDir().resolve("veiled").resolve("world.properties"), server.overworld());
        var worldRoot = net.fabricmc.loader.api.FabricLoader.getInstance().getGameDir().resolve("veiled-worlds");
        var templateStore = new WorldTemplateStore(worldRoot.resolve("templates"));
        var transactionStore = new MapSaveTransactionStore(net.fabricmc.loader.api.FabricLoader.getInstance()
            .getConfigDir().resolve("veiled").resolve("map-transactions"));
        new MapSaveRecovery(maps, templateStore, transactionStore).recover();
        var levelLifecycle = new net.methanium.veiled.world.MinecraftServerLevelLifecycle(server);
        worldHost = new MinecraftWorldHost(server,
            new MinecraftDynamicDimensionBackend(server, levelLifecycle,
                templateStore,
                worldRoot.resolve("runtime")), worldConfig);
        worldHost.lobby();
        var playerStorage = ((net.methanium.veiled.mixin.PlayerListDataAccess) server.getPlayerList())
            .veiled$playerDataStorage();
        java.nio.file.Path playerDirectory = ((net.methanium.veiled.mixin.PlayerDataStorageAccess)
            playerStorage).veiled$playerDirectory().toPath();
        int repaired = PlayerDataSafety.repairDirectory(playerDirectory, PlayerPersistenceAnchor.from(worldHost.lobby()));
        if (repaired > 0) {
            net.methanium.veiled.Veiled.LOGGER.warn(
                "Repaired {} player data file(s) that referenced disposable Veiled runtime dimensions", repaired);
        }
        sessions = new GameSessionFactory(server, hands, worldHost, MatchAuditStore.defaultStore(), content);
        var editorRegistry = new EditorRuntimeRegistry();
        var editorPublisher = new net.methanium.veiled.network.MapEditorViewPublisher(server, editorRegistry);
        var commandStateListener = new net.methanium.veiled.map.MapEditorListener() {
            @Override
            public void changed(UUID administrator, net.methanium.veiled.map.MapEditorStatus status) {
                ServerPlayer player = server.getPlayerList().getPlayer(administrator);
                if (player != null) commandTreeSync.refresh(player);
            }
        };
        var editorListeners = net.methanium.veiled.map.MapEditorListeners.combine(
            editorPublisher, commandStateListener);
        mapAdmin = new MapAdministrationService(new MapEditorService(maps, editorRegistry, editorListeners),
            this::isWaitingOperational);
        editorWorlds = new MapEditorWorldController(server, nextTick, mapAdmin, maps, worldHost,
            new MapRevisionCommitter(worldHost, transactionStore), editorRegistry,
            commandTreeSync::refreshAdministrators);
        commandVisibilityTracker.reset(commandVisibility());
    }

    public void tick() {
        try {
            long tick = server.getTickCount();
            editorWorlds.tick();
            finishPendingMatchStart(tick);
            finishPendingPreviews();
            processPendingHandCleanup();
            releaseEmptyDeferredPreviews();
            editorWorlds.releaseEmptyDeferredCleanup();
            processPendingConnections(tick);
            if (tick % INVENTORY_SWEEP_INTERVAL == 0) enforceInventories();
            retryFailedStartCleanup(tick);
            retryAncillaryShutdowns(tick);
            GameSession active = session();
            if (active == null) {
                if (roleSetupDirty) {
                    roleSetupDirty = false;
                    roleSetupRevision++;
                    validationCache.clear();
                    publishRoleSetup();
                }
                return;
            }
            if (!active.finished()) active.tick(tick);
            if (active.finished()) tryFinishAutomatically(active, tick);
        } finally {
            syncCommandVisibility();
        }
    }

    public CommandVisibility commandVisibility() {
        boolean waiting = isWaitingOperational();
        AdministrationAvailability administration = administrationAvailability(null);
        return new CommandVisibility(waiting, administration.canStart(), administration.canStop(),
            hasPendingCleanup(), waiting && hasDeferredMapCleanup(), canMigrateMapWorldNow(),
            canForceNightProgress(), waiting && hasRolesToEnable(), waiting && hasRolesToDisable(),
            waiting && hasGameOverrides());
    }

    private boolean canMigrateMapWorldNow() {
        return isWaitingOperational()
            && maps.hasLegacyMaps()
            && !mapAdmin.hasActiveSessions()
            && !editorWorlds.hasPendingPreparation()
            && !editorWorlds.hasRegisteredRuntimes();
    }

    private void syncCommandVisibility() {
        switch (commandVisibilityTracker.update(commandVisibility())) {
            case NONE -> { }
            case ADMINISTRATORS -> commandTreeSync.refreshAdministrators();
            case ALL_PLAYERS -> commandTreeSync.refreshAll();
        }
    }

    private void refreshAllCommandTreesNow() {
        commandVisibilityTracker.reset(commandVisibility());
        commandTreeSync.refreshAll();
    }

    public void startGame() {
        requireWaiting();
        GameStartCheck check = checkStart();
        if (!check.ready()) throw new VeiledOperationException(check.issues().stream()
            .filter(issue -> issue.severity() == IssueSeverity.ERROR).map(ValidationIssue::message).toList());
        resetHands();
        List<UUID> participants = List.copyOf(check.players());
        Set<UUID> connectedParticipants = Set.copyOf(check.connectedPlayers());
        Map<UUID, String> participantNames = Map.copyOf(check.playerNames());
        RosterConfiguration rosterConfiguration = waitingConfig.roster().configuration();
        long matchSeed = new java.util.SplittableRandom().nextLong();
        RoleRoster preparedRoster = rosterAllocator.allocate(
            participants, rosterConfiguration, List.of(), new java.util.Random(matchSeed));
        List<String> rosterErrors = net.methanium.veiled.game.role.RosterPreflight.validate(
            rosterConfiguration, preparedRoster, content);
        if (!rosterErrors.isEmpty()) throw new IllegalStateException("RosterPlanner produced an invalid roster: " + rosterErrors);
        MatchId matchId = MatchId.create();
            MapDefinition map = maps.require(waitingConfig.mapId());
            GameConfig effectiveConfig = resolveGameConfig(map, waitingConfig.gameOverrides());
            RuntimeMap runtimeMap = null;
        GameSession candidate = null;
        try {
            runtimeMap = worldHost.createMatchWorld(map, matchId);
            candidate = sessions.create(matchId, effectiveConfig, rosterConfiguration, participants, connectedParticipants,
                participantNames, runtimeMap,
                preparedRoster, matchSeed);
            pendingMatchStart = new PendingMatchStart(matchId, candidate, runtimeMap,
                worldHost.prepareMatchWorld(runtimeMap));
            refreshAllCommandTreesNow();
        } catch (RuntimeException failure) {
            activeMatch = null;
            RuntimeException cleanupFailure = null;
            long tick = server.getTickCount();
            if (runtimeMap != null) {
                PendingFailedStartCleanup pending = new PendingFailedStartCleanup(matchId, candidate, runtimeMap, tick);
                FailedStartCleanupAttempt attempt = attemptFailedStartCleanup(pending);
                cleanupFailure = appendFailure(cleanupFailure, attempt.failure());
                if (!attempt.complete()) {
                    pending.failures = 1;
                    pending.nextAttemptTick = tick + failedStartRetryDelay(pending.failures);
                    pending.lastFailure = summarizeFailure(attempt.failure());
                    pending.lastLogTick = tick;
                    pendingFailedStartCleanup = pending;
                    refreshAllCommandTreesNow();
                    net.methanium.veiled.Veiled.LOGGER.error(
                        "Match {} failed to start; runtime {} remains owned by the failed-start cleanup queue",
                        matchId, runtimeMap.runtimeId(), attempt.failure());
                }
            } else if (candidate != null) {
                ShutdownProgress shutdown = candidate.attemptShutdown();
                cleanupFailure = appendFailure(cleanupFailure, shutdown.worldFailure());
                cleanupFailure = appendFailure(cleanupFailure, shutdown.ancillaryFailure());
                if (!shutdown.ancillaryComplete()) queueAncillaryShutdown(candidate, tick);
            }
            if (cleanupFailure != null) failure.addSuppressed(cleanupFailure);
            throw failure;
        }
    }

    private void finishPendingMatchStart(long tick) {
        PendingMatchStart pending = pendingMatchStart;
        if (pending == null || !pending.ready().isDone()) return;
        pendingMatchStart = null;
        refreshAllCommandTreesNow();
        try {
            pending.ready().join();
            if (cancelPendingMatchStart) {
                cancelPendingMatchStart = false;
                worldHost.release(pending.runtime());
                return;
            }
            finishRetryFailures = 0;
            finishRetryNotBeforeTick = 0;
            activeMatch = new ActiveMatch(pending.session(), pending.runtime());
            pending.session().start();
            refreshAllCommandTreesNow();
        } catch (RuntimeException failure) {
            activeMatch = null;
            PendingFailedStartCleanup cleanup = new PendingFailedStartCleanup(
                pending.matchId(), pending.session(), pending.runtime(), tick);
            FailedStartCleanupAttempt attempt = attemptFailedStartCleanup(cleanup);
            if (!attempt.complete()) {
                cleanup.failures = 1;
                cleanup.nextAttemptTick = tick + failedStartRetryDelay(cleanup.failures);
                pendingFailedStartCleanup = cleanup;
                refreshAllCommandTreesNow();
            }
            if (attempt.failure() != null) failure.addSuppressed(attempt.failure());
            net.methanium.veiled.Veiled.LOGGER.error("Could not start match {} after map preparation",
                pending.matchId(), failure);
        }
    }

    public void setRoleEnabled(String roleId, boolean enabled) {
        requireWaiting();
        commitRoster(rosterEditor.setRoleEnabled(waitingConfig.roster(), roleId, enabled));
    }

    public void setRosterCounts(RosterCounts counts) {
        requireWaiting();
        commitRoster(rosterEditor.setCounts(waitingConfig.roster(), counts));
    }

    public void applyRolePoolOperation(RolePoolOperation operation) {
        requireWaiting();
        WaitingRosterConfig next = switch (operation) {
            case ENABLE_ALL -> rosterEditor.enableAll(waitingConfig.roster());
            case DISABLE_ALL -> rosterEditor.disableAll(waitingConfig.roster());
        };
        commitRoster(next);
    }

    private void commitRoster(WaitingRosterConfig roster) {
        WaitingConfig candidate = waitingConfig.withRoster(roster);
        ConfigStore.saveWaitingConfig(candidate);
        waitingConfig = candidate;
        roleSetupRevision++;
        validationCache.clear();
        publishRoleSetup();
        syncCommandVisibility();
    }

    private RosterConfigurationValidator.Result validateRosterConfiguration(RosterConfiguration configuration, int playerCount) {
        ValidationKey key = new ValidationKey(configuration.publicCounts(), playerCount,
            configuration.possibleRoleIds().stream().sorted().toList());
        return validationCache.computeIfAbsent(key,
            ignored -> rosterConfigurationValidator.validate(configuration, playerCount));
    }

    public net.methanium.veiled.network.view.RoleSetupView roleSetupView() {
        requireWaiting();
        RosterConfiguration configuration = waitingConfig.roster().configuration();
        java.util.Set<String> selectedRoles = configuration.possibleRoleIds();
        int playerCount = waitingParticipants().size();
        var validation = validateRosterConfiguration(configuration, playerCount);
        List<net.methanium.veiled.network.view.RoleSetupIssueView> issues = validation.issues().stream()
            .map(issue -> new net.methanium.veiled.network.view.RoleSetupIssueView(
                net.methanium.veiled.network.view.RoleSetupIssueSeverity.ERROR, issue.code(), issue.message()))
            .collect(java.util.stream.Collectors.toCollection(ArrayList::new));
        List<net.methanium.veiled.network.view.RoleSetupArchetypeView> summaries = new ArrayList<>();
        for (var archetype : net.methanium.veiled.game.role.RoleArchetype.values()) {
            int candidates = (int) selectedRoles.stream().map(content::role)
                .filter(role -> role.archetype() == archetype).count();
            summaries.add(new net.methanium.veiled.network.view.RoleSetupArchetypeView(
                archetype.name(), configuration.publicCounts().get(archetype), candidates));
        }
        List<net.methanium.veiled.network.view.RoleSetupEntryView> roles = content.allRoles().stream()
            .sorted(java.util.Comparator.comparing(net.methanium.veiled.game.role.RoleDefinition::archetype)
                .thenComparing(net.methanium.veiled.game.role.RoleDefinition::id))
            .map(role -> new net.methanium.veiled.network.view.RoleSetupEntryView(
                net.methanium.veiled.network.RoleViewProjector.project(role),
                selectedRoles.contains(role.id()), validation.impossibleRoles().contains(role.id()),
                validation.guaranteedRoles().contains(role.id())))
            .toList();
        List<net.methanium.veiled.network.view.RosterPresetOptionView> presets = content.presets().values().stream()
            .sorted(java.util.Comparator.comparing(RosterPreset::id))
            .map(preset -> new net.methanium.veiled.network.view.RosterPresetOptionView(
                preset.id(), preset.supports(playerCount))).toList();
        return new net.methanium.veiled.network.view.RoleSetupView(roleSetupRevision,
            waitingConfig.roster().sourcePresetId(), playerCount, presets, summaries, roles, issues);
    }

    public java.util.Set<String> configuredRoleIds() { return waitingConfig.roster().configuration().possibleRoleIds(); }

    private void publishRoleSetup() {
        var payload = new net.methanium.veiled.network.payload.RoleSetupPayload(roleSetupView(), false);
        for (ServerPlayer player : server.getPlayerList().getPlayers()) {
            if (VeiledPermissions.canAdminister(player.createCommandSourceStack())) {
                ServerPlayNetworking.send(player, payload);
            }
        }
    }

    public void toggleHand(UUID playerId) {
        if (session() != null) session().requireParticipant(playerId);
        HandState state = hands.toggle(playerId);
        broadcastHandState(playerId, state);
        if (session() != null) session().views().publishAll();
    }

    private void broadcastHandState(UUID playerId, HandState state) {
        HandStatePayload payload = new HandStatePayload(playerId, state);
        for (ServerPlayer player : server.getPlayerList().getPlayers()) ServerPlayNetworking.send(player, payload);
    }

    private void resetHands() {
        for (UUID playerId : hands.clearAll().keySet()) broadcastHandState(playerId, HandState.DOWN);
    }

    private void synchronizeHands(ServerPlayer target) {
        for (var entry : hands.snapshot().entrySet()) {
            ServerPlayNetworking.send(target, new HandStatePayload(entry.getKey(), entry.getValue()));
        }
    }

    public HandStateService hands() { return hands; }
    public GameState state() { return session() == null ? GameState.WAITING : GameState.PLAYING; }
    public GameSession session() { return activeMatch == null ? null : activeMatch.session(); }
    public List<net.methanium.veiled.debug.AuditEntry> auditEntries() {
        return session() == null ? List.of() : session().auditEntries();
    }
    public WaitingConfig waitingConfig() { return waitingConfig; }

    private boolean isWaitingOperational() {
        return session() == null
            && pendingMatchStart == null
            && pendingFailedStartCleanup == null;
    }

    public AdministrationAvailability administrationAvailability(UUID administrator) {
        boolean active = session() != null;
        boolean starting = pendingMatchStart != null;
        boolean failedCleanup = pendingFailedStartCleanup != null;
        boolean editorOpen = administrator != null && mapAdmin.hasActiveSession(administrator);
        boolean editorLoading = administrator != null && editorWorlds.hasPendingPreparation(administrator);
        boolean operational = isWaitingOperational();
        boolean canStart = operational
            && !mapAdmin.hasActiveSessions()
            && !editorWorlds.hasPendingPreparation()
            && !editorWorlds.hasRegisteredRuntimes()
            && !editorWorlds.hasDeferredCleanup()
            && pendingPreviews.isEmpty();

        return new AdministrationAvailability(
            operational,
            active,
            starting,
            failedCleanup,
            editorOpen,
            editorLoading,
            editorWorlds.hasDeferredCleanup(),
            canStart,
            hasPendingCleanup()
        );
    }

    public List<UUID> lobbyPlayers() {
        return session() == null ? waitingParticipants() : session().players().stream().map(GamePlayer::id).toList();
    }

    public List<UUID> waitingParticipants() {
        return waitingRosterSnapshot().participants();
    }

    public JoinState waitingJoinState(UUID playerId) { return waitingRoster.state(playerId); }

    public void setWaitingJoinState(UUID playerId, String knownName, JoinState state) {
        requireWaiting();
        boolean online = server.getPlayerList().getPlayer(playerId) != null;
        boolean before = waitingRoster.participates(playerId, online);
        boolean changed = waitingRoster.setState(playerId, knownName, state);
        boolean after = waitingRoster.participates(playerId, online);
        if (changed) waitingRosterStore.save(waitingRoster);
        if (before != after) markRoleSetupDirty();
    }

    public void explicitlyJoin(UUID playerId, String name) { setWaitingJoinState(playerId, name, JoinState.EXPLICIT_YES); }
    public void explicitlyLeave(UUID playerId, String name) { setWaitingJoinState(playerId, name, JoinState.EXPLICIT_NO); }
    public void resetJoinState(UUID playerId, String name) { setWaitingJoinState(playerId, name, JoinState.UNDECIDED); }

    public List<WaitingRoster.Entry> waitingRosterEntries() { return waitingRoster.entries(); }

    public UUID resolveKnownPlayer(String value) {
        try { return UUID.fromString(value); } catch (IllegalArgumentException ignored) {}
        for (ServerPlayer player : server.getPlayerList().getPlayers()) {
            if (player.getGameProfile().name().equalsIgnoreCase(value)) {
                if (waitingRoster.remember(player.getUUID(), player.getGameProfile().name())) waitingRosterStore.save(waitingRoster);
                return player.getUUID();
            }
        }
        return waitingRoster.findByName(value).map(WaitingRoster.Entry::playerId)
            .orElseThrow(() -> new GameRuleException("Unknown Veiled player: " + value));
    }

    public String knownPlayerName(UUID playerId) {
        ServerPlayer online = server.getPlayerList().getPlayer(playerId);
        if (online != null) return online.getGameProfile().name();
        return waitingRoster.find(playerId).map(WaitingRoster.Entry::lastKnownName).orElse(playerId.toString());
    }

    public record WaitingPlayerStatus(UUID playerId, String name, JoinState state, boolean online, boolean included) {}

    public List<WaitingPlayerStatus> waitingPlayerStatuses() {
        Map<UUID, String> online = onlinePlayerNames();
        java.util.LinkedHashSet<UUID> ids = new java.util.LinkedHashSet<>();
        waitingRoster.entries().forEach(entry -> ids.add(entry.playerId()));
        ids.addAll(online.keySet());
        return ids.stream().map(id -> {
            boolean connected = online.containsKey(id);
            JoinState state = waitingRoster.state(id);
            String name = online.getOrDefault(id, waitingRoster.find(id)
                .map(WaitingRoster.Entry::lastKnownName).orElse(id.toString()));
            return new WaitingPlayerStatus(id, name, state, connected, state.participates(connected));
        }).sorted(java.util.Comparator.comparing(WaitingPlayerStatus::name, String.CASE_INSENSITIVE_ORDER)).toList();
    }

    private Map<UUID, String> onlinePlayerNames() {
        Map<UUID, String> result = new java.util.LinkedHashMap<>();
        for (ServerPlayer player : server.getPlayerList().getPlayers())
            result.put(player.getUUID(), player.getGameProfile().name());
        return result;
    }

    private WaitingRoster.Snapshot waitingRosterSnapshot() { return waitingRoster.snapshot(onlinePlayerNames()); }

    public boolean inventoryRestricted(ServerPlayer player) {
        GameSession active = session();
        return active != null ? active.findPlayer(player.getUUID()) != null : waitingRoster.participates(player.getUUID(), true);
    }

    private void enforceInventories() {
        for (ServerPlayer player : server.getPlayerList().getPlayers()) {
            if (!inventoryRestricted(player)) continue;
            if (VeiledInventoryPolicy.enforceRestrictedStorage(player)) {
                net.methanium.veiled.Veiled.LOGGER.warn(
                    "Removed items from disabled inventory slots for {}",
                    player.getGameProfile().name()
                );
            }
        }
    }

    public void selectMap(String id) {
        requireWaiting();
        if (mapAdmin.hasActiveSessionFor(id)) throw new VeiledOperationException("Cannot select a map while it is being edited.");
        MapDefinition map = maps.require(id);
        resolveGameConfig(map, waitingConfig.gameOverrides());
        WaitingConfig candidate = waitingConfig.withMapId(id);
        ConfigStore.saveWaitingConfig(candidate);
        waitingConfig = candidate;
        gameSettingsChanged();
    }

    public void applyPreset(String id, int targetPlayerCount) {
        requireWaiting();
        try {
            commitRoster(rosterEditor.applyPreset(id, targetPlayerCount));
        } catch (IllegalArgumentException failure) {
            throw new VeiledOperationException(failure.getMessage());
        }
    }

    public void applyPreset(String id) { applyPreset(id, waitingParticipants().size()); }

    public void reloadConfig() {
        requireWaiting();
        WaitingConfig loaded = ConfigStore.loadWaitingConfig();
        validateWaitingConfiguration(loaded);
        waitingConfig = loaded;
        gameSettingsChanged();
        roleSetupRevision++;
        validationCache.clear();
        publishRoleSetup();
    }

    public void saveConfig() {
        requireWaiting();
        validateWaitingConfiguration(waitingConfig);
        ConfigStore.saveWaitingConfig(waitingConfig);
    }

    public MapRepository maps() { return maps; }
    public MapAdministrationService mapAdmin() { return mapAdmin; }

    public boolean hasUsableMapWorld(MapDefinition map) {
        return !net.methanium.veiled.map.MapDefinitionMigration.isLegacyWorldReference(map)
            && worldHost.templateState(map) == net.methanium.veiled.world.WorldState.AVAILABLE;
    }

    public boolean canOpenMapEditor(MapDefinition map) {
        return hasUsableMapWorld(map)
            && !mapAdmin.hasActiveSessionFor(map.id())
            && !editorWorlds.hasPendingPreparationForMap(map.id());
    }

    public boolean hasDeferredMapCleanup() {
        return editorWorlds.hasDeferredCleanup();
    }

    public boolean canForceNightProgress() {
        GameSession active = session();
        if (active == null) return false;
        return switch (active.phase()) {
            case NIGHT_SELECTION -> true;
            case NIGHT_RESOLUTION -> active.prompts().hasPending();
            default -> false;
        };
    }

    public boolean hasRolesToEnable() {
        return content.roles().keySet().stream().anyMatch(role -> !configuredRoleIds().contains(role));
    }

    public boolean hasRolesToDisable() {
        return !configuredRoleIds().isEmpty();
    }

    public boolean hasGameOverrides() {
        var overrides = waitingConfig.gameOverrides();
        return java.util.Arrays.stream(net.methanium.veiled.config.GameSettingKey.values())
            .anyMatch(key -> key.overrideValue(overrides) != null);
    }

    private net.methanium.veiled.world.WorldState mapWorldState(MapDefinition map) {
        if (net.methanium.veiled.map.MapDefinitionMigration.isLegacyWorldReference(map)) {
            return net.methanium.veiled.world.WorldState.UNAVAILABLE;
        }
        return worldHost.templateState(map);
    }

    public net.methanium.veiled.map.MapCompatibilityReport analyzeMap(MapDefinition map, int playerCount) {
        return analyzeMap(map, playerCount, mapWorldState(map));
    }

    private net.methanium.veiled.map.MapCompatibilityReport analyzeMap(
            MapDefinition map, int playerCount, net.methanium.veiled.world.WorldState state) {
        GameConfig config = resolveGameConfig(map, waitingConfig.gameOverrides());
        return maps.analyzeCompatibility(map, playerCount, config, state);
    }

    public GameConfig effectiveGameConfig() {
        if (waitingConfig.mapId() == null) throw new IllegalStateException("No map selected");
        return resolveGameConfig(maps.require(waitingConfig.mapId()), waitingConfig.gameOverrides());
    }

    public net.methanium.veiled.network.view.GameSettingsView gameSettingsView() {
        MapDefinition map = maps.require(waitingConfig.mapId());
        GameConfig defaults = map.gameDefaults();
        GameConfigOverrides overrides = waitingConfig.gameOverrides();
        GameConfig effective = GameConfigResolver.resolve(defaults, overrides);
        List<net.methanium.veiled.network.view.GameSettingEntryView> entries =
            java.util.Arrays.stream(GameSettingKey.values()).map(key -> {
                Object override = key.overrideValue(overrides);
                return new net.methanium.veiled.network.view.GameSettingEntryView(key.id(),
                    key.format(key.value(defaults)), override == null ? null : key.format(override),
                    key.format(key.value(effective)), key.type().name(),
                    key.inputValue(override != null ? override : key.value(effective)));
            }).toList();
        return new net.methanium.veiled.network.view.GameSettingsView(gameSettingsRevision, map.id(), entries,
            GameConfigValidator.errors(effective));
    }

    private void gameSettingsChanged() {
        gameSettingsRevision++;
        var payload = new net.methanium.veiled.network.payload.GameSettingsPayload(gameSettingsView(), false);
        for (ServerPlayer player : server.getPlayerList().getPlayers()) {
            if (VeiledPermissions.canAdminister(player.createCommandSourceStack())) ServerPlayNetworking.send(player, payload);
        }
        syncCommandVisibility();
    }

    private GameConfig resolveGameConfig(MapDefinition map, GameConfigOverrides overrides) {
        GameConfig config = GameConfigResolver.resolve(map.gameDefaults(), overrides);
        GameConfigValidator.validate(config);
        return config;
    }

    static void validateEffectiveConfiguration(MapDefinition map, GameConfigOverrides overrides) {
        GameConfigValidator.validate(GameConfigResolver.resolve(map.gameDefaults(), overrides));
    }

    private void requireSelectedMapDefaultsStable() {
        String mapId = waitingConfig.mapId();
        if (mapId != null && mapAdmin.hasActiveSessionFor(mapId)) {
            throw new VeiledOperationException("Finish or cancel editing the selected map before changing game overrides.");
        }
    }

    private void validateWaitingConfiguration(WaitingConfig candidate) {
        ConfigValidator.validate(candidate);
        if (candidate.mapId() != null) {
            MapDefinition map = maps.require(candidate.mapId());
            resolveGameConfig(map, candidate.gameOverrides());
        }
        for (String roleId : candidate.roster().configuration().possibleRoleIds()) content.role(roleId);
    }

    public void setGameOverride(GameSettingKey key, String raw) {
        applyGameOverrideChanges(List.of(new net.methanium.veiled.config.GameSettingOverrideChange.Set(key, raw)));
    }

    public void applyGameOverrideChanges(List<net.methanium.veiled.config.GameSettingOverrideChange> changes) {
        requireWaiting();
        requireSelectedMapDefaultsStable();
        GameConfigOverrides next = GameConfigOverridesEditor.apply(waitingConfig.gameOverrides(), changes);
        resolveGameConfig(maps.require(waitingConfig.mapId()), next);
        WaitingConfig candidate = waitingConfig.withGameOverrides(next);
        ConfigStore.saveWaitingConfig(candidate);
        waitingConfig = candidate;
        gameSettingsChanged();
    }

    public void clearGameOverride(GameSettingKey key) {
        applyGameOverrideChanges(List.of(new net.methanium.veiled.config.GameSettingOverrideChange.Clear(key)));
    }

    public void clearGameOverrides() {
        requireWaiting();
        requireSelectedMapDefaultsStable();
        GameConfigOverrides next = GameConfigOverrides.none();
        resolveGameConfig(maps.require(waitingConfig.mapId()), next);
        WaitingConfig candidate = waitingConfig.withGameOverrides(next);
        ConfigStore.saveWaitingConfig(candidate);
        waitingConfig = candidate;
        gameSettingsChanged();
    }

    public void setMapGameDefault(ServerPlayer admin, GameSettingKey key, String raw) {
        applyMapGameDefaults(admin, java.util.Map.of(key, raw));
    }

    public void applyMapGameDefaults(ServerPlayer admin, java.util.Map<GameSettingKey, String> changes) {
        var draft = mapAdmin.draft(admin.getUUID());
        if (draft == null) throw new VeiledOperationException("No map edit in progress.");
        GameConfig updated = net.methanium.veiled.config.GameConfigEditor.apply(draft.gameDefaults(), changes);
        if (draft.id().equals(waitingConfig.mapId())) {
            GameConfigValidator.validate(GameConfigResolver.resolve(updated, waitingConfig.gameOverrides()));
        }
        mapAdmin.setGameDefaults(admin, updated);
    }

    public PlayerPersistenceAnchor permanentPersistenceAnchor() {
        return PlayerPersistenceAnchor.from(worldHost.lobby());
    }

    public void openMapEditor(ServerPlayer editor, String mapId) { editorWorlds.open(editor, mapId); }
    public void migrateLegacyMap(ServerPlayer administrator, String mapId) {
        requireMapMigrationAvailable();
        try {
            editorWorlds.migrateLegacy(administrator, mapId);
        } finally {
            syncCommandVisibility();
        }
    }

    private void requireMapMigrationAvailable() {
        requireWaiting();
        if (mapAdmin.hasActiveSessions() || editorWorlds.hasPendingPreparation()
                || editorWorlds.hasRegisteredRuntimes()) {
            throw new VeiledOperationException("Finish loading or close active map editors "
                + "and clean up their runtimes before migrating a map.");
        }
    }
    public void createMapEditor(ServerPlayer editor, String mapId, double radius) { editorWorlds.create(editor, mapId, radius); }
    public void importMapEditor(ServerPlayer editor, String mapId, String directory, double radius) {
        java.nio.file.Path path = java.nio.file.Path.of(directory);
        if (path.isAbsolute() || path.normalize().startsWith("..")) {
            throw new IllegalArgumentException("Use a world directory inside the server folder");
        }
        editorWorlds.create(editor, mapId, radius,
            new net.methanium.veiled.world.WorldSource.Directory(path, "minecraft:overworld"));
    }
    public void cloneMapEditor(ServerPlayer editor, String mapId, String dimension, double radius) {
        editorWorlds.create(editor, mapId, radius, new net.methanium.veiled.world.WorldSource.ExistingLevel(dimension));
    }
    public void forkMap(ServerPlayer editor, String sourceId, String targetId) {
        editorWorlds.cloneMap(editor, sourceId, targetId);
    }
    public void saveMapEditor(ServerPlayer editor) {
        MapDefinition definition = mapAdmin.prepareSave(editor);
        boolean selected = definition.id().equals(waitingConfig.mapId());
        if (selected) resolveGameConfig(definition, waitingConfig.gameOverrides());
        try {
            editorWorlds.savePrepared(editor, definition);
        } catch (RuntimeException failure) {
            if (selected && wasCommitted(definition)) gameSettingsChanged();
            throw failure;
        }
        if (selected) gameSettingsChanged();
    }

    private boolean wasCommitted(MapDefinition definition) {
        MapDefinition current = maps.get(definition.id());
        return current != null && current.revision() == definition.revision();
    }
    public void cancelMapEditor(ServerPlayer editor) { editorWorlds.cancel(editor); }
    public int cleanupMapRuntimes() {
        requireWaiting();
        return editorWorlds.retryDeferredCleanup();
    }

    public boolean restrictedPlayer(ServerPlayer player) {
        if (player.isCreative() || player.isSpectator()) return false;
        return session() != null
            ? session().findPlayer(player.getUUID()) != null
            : waitingRoster.participates(player.getUUID(), true);
    }

    public void reloadMaps() {
        requireWaiting();
        if (mapAdmin.hasActiveSessions() || editorWorlds.hasPendingPreparation()) {
            throw new VeiledOperationException("Cannot reload maps while a map editor is loading or active.");
        }
        maps.reload();
        if (waitingConfig.mapId() != null) {
            resolveGameConfig(maps.require(waitingConfig.mapId()), waitingConfig.gameOverrides());
            gameSettingsChanged();
        }
        syncCommandVisibility();
    }

    public void gotoMap(UUID playerId, String id) {
        requireWaiting();
        MapDefinition map = maps.get(id);
        ServerPlayer player = server.getPlayerList().getPlayer(playerId);
        if (map == null) throw new IllegalArgumentException("Unknown map: " + id);
        requireUsableMapWorld(map);
        if (player == null) throw new IllegalArgumentException("Player is offline");
        if (pendingPreviews.containsKey(playerId)) {
            throw new IllegalStateException("A map preview is still loading");
        }
        releaseMapPreview(playerId);
        RuntimeMap preview = worldHost.createPreviewWorld(map, playerId);
        try {
            pendingPreviews.put(playerId, new PendingPreview(preview, worldHost.preparePreviewWorld(preview)));
        } catch (RuntimeException failure) {
            try { worldHost.release(preview); }
            catch (RuntimeException cleanup) { failure.addSuppressed(cleanup); }
            throw failure;
        }
    }

    private void finishPendingPreviews() {
        for (var entry : List.copyOf(pendingPreviews.entrySet())) {
            UUID playerId = entry.getKey();
            PendingPreview pending = entry.getValue();
            if (!pending.ready().isDone()) continue;
            pendingPreviews.remove(playerId, pending);
            boolean cancelled = cancelledPreviews.remove(playerId);
            try {
                pending.ready().join();
                ServerPlayer player = server.getPlayerList().getPlayer(playerId);
                if (!cancelled && player != null) {
                    MinecraftPlayerAdapter.teleport(player, pending.runtime().level(),
                        pending.runtime().definition().daySpawn());
                    player.setGameMode(GameType.CREATIVE);
                    mapPreviews.put(playerId, pending.runtime());
                    continue;
                }
            } catch (RuntimeException failure) {
                net.methanium.veiled.Veiled.LOGGER.error("Could not prepare map preview for {}", playerId, failure);
            }
            try { worldHost.release(pending.runtime()); }
            catch (RuntimeException failure) {
                deferredPreviewCleanup.put(pending.runtime().runtimeId(), pending.runtime());
                net.methanium.veiled.Veiled.LOGGER.error("Could not release unfinished preview {}",
                    pending.runtime().runtimeId(), failure);
            }
        }
    }

    private void requireUsableMapWorld(MapDefinition map) {
        if (net.methanium.veiled.map.MapDefinitionMigration.isLegacyWorldReference(map)) {
            throw new VeiledOperationException("Map '" + map.id() + "' still uses legacy world '"
                + map.worldTemplateId() + "'. Migrate it with /veiled map migrate-world " + map.id() + ".");
        }
        if (worldHost.templateState(map) != net.methanium.veiled.world.WorldState.AVAILABLE) {
            throw new VeiledOperationException("Map '" + map.id() + "' is missing template "
                + map.worldTemplateId() + "@" + map.revision() + ".");
        }
    }

    public void nominate(UUID matchId, UUID nominator, UUID nominee) { requireSession(matchId).nominate(nominator, nominee); }
    public void selectAbility(UUID matchId, UUID actor, UUID abilityInstance, AbilityTarget target) {
        requireSession(matchId).selectAbility(actor, abilityInstance, target);
    }
    public void clearAbilityDecision(UUID matchId, UUID actor, UUID abilityInstance) {
        requireSession(matchId).clearNightDecision(actor, abilityInstance);
    }

    public void passAbility(UUID matchId, UUID actor, UUID abilityInstance) {
        requireSession(matchId).passAbility(actor, abilityInstance);
    }
    public void setNightReady(UUID matchId, UUID playerId, boolean ready) {
        requireSession(matchId).setNightReady(playerId, ready);
    }
    public void answerPrompt(UUID matchId, UUID player, UUID prompt, AbilityTarget target) {
        requireSession(matchId).answerPrompt(player, prompt, target);
    }
    public void skipPrompt(UUID matchId, UUID player, UUID prompt) { requireSession(matchId).skipPrompt(player, prompt); }

    public void forceNightProgress() {
        GameSession active = requireSession();
        switch (active.phase()) {
            case NIGHT_SELECTION -> {
                active.forceCloseNightSelection();
            }
            case NIGHT_RESOLUTION -> {
                if (!active.prompts().hasPending()) {
                    throw new VeiledOperationException("Night resolution is not waiting for a prompt.");
                }
                int forced = active.prompts().forceResolvePending();
                active.audit("admin_force_night_prompts", Integer.toString(forced));
            }
            default -> throw new VeiledOperationException("The game is not waiting on night input.");
        }
        active.views().publishAll();
    }

    private GameSession requireSession() {
        GameSession active = session();
        if (active == null) throw new GameRuleException("NO_ACTIVE_GAME");
        return active;
    }

    private GameSession requireSession(UUID matchId) {
        GameSession active = requireSession();
        if (!active.matchId().value().equals(matchId)) throw new GameRuleException("STALE_MATCH");
        return active;
    }

    public void resynchronize(UUID playerId) {
        if (session() != null) session().views().publish(playerId);
    }

    public void finishSession(GameSession finished) {
        ActiveMatch active = activeMatch;
        if (active == null || active.session() != finished) return;
        ShutdownProgress progress = finished.attemptShutdown();
        if (!progress.worldReleaseReady()) {
            RuntimeException failure = progress.worldFailure();
            if (failure == null) failure = new IllegalStateException("Match is not ready for world release");
            if (progress.ancillaryFailure() != null) failure.addSuppressed(progress.ancillaryFailure());
            throw failure;
        }
        worldHost.release(active.runtimeMap());
        activeMatch = null;
        refreshAllCommandTreesNow();
        try {
            resetHands();
        } catch (RuntimeException exception) {
            net.methanium.veiled.Veiled.LOGGER.error("Match {} ended, but hand-state cleanup failed",
                finished.matchId(), exception);
        }
        if (!progress.ancillaryComplete()) {
            queueAncillaryShutdown(finished, server.getTickCount());
            if (progress.ancillaryFailure() != null) {
                net.methanium.veiled.Veiled.LOGGER.error(
                    "Match {} runtime was released, but ancillary shutdown cleanup is incomplete",
                    finished.matchId(), progress.ancillaryFailure());
            }
        }
    }

    private void queueAncillaryShutdown(GameSession session, long tick) {
        pendingAncillaryShutdowns.computeIfAbsent(session, ignored -> new AncillaryShutdownRetry(tick));
    }

    private static long ancillaryRetryDelay(int failures) {
        return RetryPolicy.ancillaryDelay(failures);
    }

    private static long failedStartRetryDelay(int failures) {
        return RetryPolicy.failedStartDelay(failures);
    }

    private FailedStartCleanupAttempt attemptFailedStartCleanup(PendingFailedStartCleanup pending) {
        RuntimeException failure = null;
        ShutdownProgress shutdown = null;
        if (pending.session != null) {
            shutdown = pending.session.attemptShutdown();
            failure = appendFailure(failure, shutdown.worldFailure());
            if (!shutdown.worldReleaseReady()) {
                failure = appendFailure(failure, shutdown.ancillaryFailure());
                if (failure == null) failure = new IllegalStateException(
                    "Failed-start session is not ready for world release");
                return new FailedStartCleanupAttempt(false, failure);
            }
        }
        try {
            worldHost.release(pending.runtimeMap);
        } catch (RuntimeException exception) {
            return new FailedStartCleanupAttempt(false, appendFailure(failure, exception));
        }
        if (pending.session != null && shutdown != null && !shutdown.ancillaryComplete()) {
            queueAncillaryShutdown(pending.session, server.getTickCount());
            failure = appendFailure(failure, shutdown.ancillaryFailure());
        }
        return new FailedStartCleanupAttempt(true, failure);
    }

    private void retryFailedStartCleanup(long tick) {
        PendingFailedStartCleanup pending = pendingFailedStartCleanup;
        if (pending == null || tick < pending.nextAttemptTick) return;
        FailedStartCleanupAttempt attempt = attemptFailedStartCleanup(pending);
        if (attempt.complete()) {
            pendingFailedStartCleanup = null;
            refreshAllCommandTreesNow();
            net.methanium.veiled.Veiled.LOGGER.info(
                "Completed cleanup of failed match startup {} runtime {} after {} retry failure(s)",
                pending.matchId, pending.runtimeMap.runtimeId(), pending.failures);
            if (attempt.failure() != null) net.methanium.veiled.Veiled.LOGGER.warn(
                "Failed-start runtime {} was released, but ancillary cleanup remains pending",
                pending.runtimeMap.runtimeId(), attempt.failure());
            return;
        }
        pending.failures++;
        long delay = failedStartRetryDelay(pending.failures);
        pending.nextAttemptTick = tick + delay;
        pending.lastFailure = summarizeFailure(attempt.failure());
        if (shouldLogRetryFailure(pending.failures, tick, pending.lastLogTick)) {
            pending.lastLogTick = tick;
            net.methanium.veiled.Veiled.LOGGER.error(
                "Failed-start cleanup for match {} runtime {} failed on retry {}; next retry in {} ticks",
                pending.matchId, pending.runtimeMap.runtimeId(), pending.failures, delay, attempt.failure());
        }
    }

    private static String summarizeFailure(Throwable failure) {
        if (failure == null) return "unknown failure";
        String message = failure.getMessage();
        return failure.getClass().getSimpleName()
            + (message == null || message.isBlank() ? "" : ": " + message);
    }

    private static boolean shouldLogRetryFailure(int failures, long tick, long lastLogTick) {
        return RetryPolicy.shouldLog(failures, tick, lastLogTick);
    }

    private void retryAncillaryShutdowns(long tick) {
        var iterator = pendingAncillaryShutdowns.entrySet().iterator();
        while (iterator.hasNext()) {
            var entry = iterator.next();
            GameSession session = entry.getKey();
            AncillaryShutdownRetry retry = entry.getValue();
            if (tick < retry.nextAttemptTick) continue;
            ShutdownProgress progress = session.attemptShutdown();
            if (progress.ancillaryComplete()) {
                iterator.remove();
                net.methanium.veiled.Veiled.LOGGER.info(
                    "Completed deferred shutdown cleanup for match {} after {} failed attempt(s) and {} ticks",
                    session.matchId(), retry.failures, tick - retry.queuedAtTick);
                continue;
            }
            retry.failures++;
            retry.nextAttemptTick = tick + ancillaryRetryDelay(retry.failures);
            retry.lastFailure = summarizeFailure(progress.ancillaryFailure());
            if (shouldLogRetryFailure(retry.failures, tick, retry.lastLogTick)) {
                retry.lastLogTick = tick;
                net.methanium.veiled.Veiled.LOGGER.error(
                    "Deferred shutdown cleanup for match {} is still failing after {} attempt(s); pending={}, next retry in {} ticks",
                    session.matchId(), retry.failures, session.pendingAncillaryShutdownSteps(),
                    retry.nextAttemptTick - tick, progress.ancillaryFailure());
            }
        }
    }

    static long finishRetryDelay(int failures) {
        return RetryPolicy.finishDelay(failures);
    }

    private void tryFinishAutomatically(GameSession active, long tick) {
        if (tick < finishRetryNotBeforeTick) return;
        try {
            finishSession(active);
            finishRetryFailures = 0;
            finishRetryNotBeforeTick = 0;
        } catch (RuntimeException failure) {
            if (activeMatch == null || activeMatch.session() != active) {
                net.methanium.veiled.Veiled.LOGGER.error(
                    "Match {} ended with a post-release cleanup failure", active.matchId(), failure);
                finishRetryFailures = 0;
                finishRetryNotBeforeTick = 0;
                return;
            }
            finishRetryFailures++;
            long delay = finishRetryDelay(finishRetryFailures);
            finishRetryNotBeforeTick = tick + delay;
            net.methanium.veiled.Veiled.LOGGER.error(
                "Could not finish match {} on attempt {}; runtime remains owned and cleanup will retry in {} ticks",
                active.matchId(), finishRetryFailures, delay, failure);
        }
    }

    public GameStartCheck checkStart() {
        if (session() != null) throw new GameRuleException("WAITING_STATE_REQUIRED");
        WaitingRoster.Snapshot roster = waitingRosterSnapshot();
        List<UUID> participants = roster.participants();
        List<ValidationIssue> issues = new ArrayList<>();
        for (UUID participant : participants) {
            if (!roster.connectedParticipants().contains(participant)) issues.add(new ValidationIssue(
                IssueSeverity.WARNING, "player.roster.offline_explicit", "players", "Player "
                    + roster.names().getOrDefault(participant, participant.toString())
                    + " is explicitly included but currently offline."));
        }
        if (pendingFailedStartCleanup != null) issues.add(error("game.cleanup.pending", "runtime",
            "A failed match startup is still being cleaned up: " + pendingFailedStartCleanup.runtimeMap.runtimeId()));
        if (pendingMatchStart != null) issues.add(error("game.start.pending", "runtime", "A match map is still loading."));
        if (!pendingPreviews.isEmpty()) issues.add(error("map.preview.pending", "runtime", "A map preview is still loading."));
        ConfigValidator.errors(waitingConfig).forEach(message -> issues.add(error("game.config.invalid", "config", message)));
        MapDefinition map = waitingConfig.mapId() == null ? null : maps.get(waitingConfig.mapId());
        if (map == null) issues.add(error("map.selection.missing", "mapId", "No map selected."));
        if (mapAdmin.hasActiveSessions()) {
            issues.add(error("map.edit.active", "map", "Finish or cancel map editing before starting a match."));
        }
        if (editorWorlds.hasRegisteredRuntimes() && !mapAdmin.hasActiveSessions()) {
            issues.add(error("map.edit.runtime_registered", "runtime", "A map editor runtime is still registered. "
                + "Clean it up before starting a match."));
        }
        if (editorWorlds.hasDeferredCleanup()) {
            issues.add(error("map.cleanup.pending", "runtime", "A map editor runtime is still awaiting cleanup."));
        }
        if (editorWorlds.hasPendingPreparation()) {
            issues.add(error("map.edit.pending", "runtime", "A map editor world is still loading."));
        }

        int playerCount = participants.size();
        RosterConfiguration rosterConfiguration = waitingConfig.roster().configuration();
        validateRosterConfiguration(rosterConfiguration, playerCount).issues().forEach(issue ->
            issues.add(error(issue.code(), "roster", issue.message())));
        if (map != null) {
            net.methanium.veiled.world.WorldState state = mapWorldState(map);
            if (net.methanium.veiled.map.MapDefinitionMigration.isLegacyWorldReference(map)) {
                issues.add(error("map.world.legacy", "worldTemplateId", "Map '" + map.id()
                    + "' still uses legacy world '" + map.worldTemplateId() + "'. Migrate it before starting."));
            } else {
                issues.addAll(analyzeMap(map, playerCount, state).validation().issues());
            }
        }
        return new GameStartCheck(participants, roster.connectedParticipants(), roster.names(), issues);
    }

    public List<String> startErrors() {
        return checkStart().issues().stream().filter(issue -> issue.severity() == IssueSeverity.ERROR)
            .map(ValidationIssue::message).toList();
    }

    private static ValidationIssue error(String code, String path, String message) {
        return new ValidationIssue(IssueSeverity.ERROR, code, path, message);
    }

    private void requireWaiting() {
        if (isWaitingOperational()) return;
        if (session() != null) throw new GameRuleException("WAITING_STATE_REQUIRED");
        if (pendingMatchStart != null) throw new VeiledOperationException("A match map is still loading");
        throw new VeiledOperationException(List.of(
            "A failed match startup is still being cleaned up. Runtime: "
                + pendingFailedStartCleanup.runtimeMap.runtimeId()));
    }

    public java.util.Optional<FailedStartCleanupStatus> failedStartCleanupStatus() {
        PendingFailedStartCleanup pending = pendingFailedStartCleanup;
        if (pending == null) return java.util.Optional.empty();
        long now = server.getTickCount();
        return java.util.Optional.of(new FailedStartCleanupStatus(pending.matchId,
            pending.runtimeMap.runtimeId(), pending.failures, Math.max(0L, now - pending.queuedAtTick),
            Math.max(0L, pending.nextAttemptTick - now), pending.lastFailure));
    }

    public List<AncillaryCleanupStatus> ancillaryCleanupStatuses() {
        long tick = server.getTickCount();
        return pendingAncillaryShutdowns.entrySet().stream().map(entry -> {
            GameSession session = entry.getKey();
            AncillaryShutdownRetry retry = entry.getValue();
            return new AncillaryCleanupStatus(session.matchId(), retry.failures,
                Math.max(0L, tick - retry.queuedAtTick), Math.max(0L, retry.nextAttemptTick - tick),
                session.pendingAncillaryShutdownSteps(), retry.lastFailure);
        }).toList();
    }

    public boolean hasPendingCleanup() {
        return pendingFailedStartCleanup != null || !pendingAncillaryShutdowns.isEmpty()
            || editorWorlds.hasDeferredCleanup() || !deferredPreviewCleanup.isEmpty();
    }

    public int retryCleanupNow() {
        int attempted = 0;
        long tick = server.getTickCount();
        if (pendingFailedStartCleanup != null) {
            pendingFailedStartCleanup.nextAttemptTick = tick;
            retryFailedStartCleanup(tick);
            attempted++;
        }
        if (!pendingAncillaryShutdowns.isEmpty()) {
            pendingAncillaryShutdowns.values().forEach(retry -> retry.nextAttemptTick = tick);
            int before = pendingAncillaryShutdowns.size();
            retryAncillaryShutdowns(tick);
            attempted += before;
        }
        try {
            attempted += editorWorlds.retryDeferredCleanup();
        } catch (RuntimeException exception) {
            net.methanium.veiled.Veiled.LOGGER.error("Manual deferred map-world cleanup failed", exception);
        }
        try {
            attempted += retryDeferredPreviews();
        } catch (RuntimeException exception) {
            net.methanium.veiled.Veiled.LOGGER.error("Manual deferred preview cleanup failed", exception);
        }
        return attempted;
    }

    public boolean stopGame() {
        if (pendingMatchStart != null) {
            cancelPendingMatchStart = true;
            return true;
        }
        GameSession active = session();
        if (active == null) return false;
        finishSession(active);
        return true;
    }

    public void shutdown() {
        RuntimeException failure = null;
        try {
            stopGame();
        } catch (RuntimeException exception) {
            failure = exception;
        }
        try {
            cleanupFailedStartOnShutdown();
        } catch (RuntimeException exception) {
            failure = appendFailure(failure, exception);
        }
        try {
            editorWorlds.shutdown();
        } catch (RuntimeException exception) {
            if (failure == null) failure = exception;
            else failure.addSuppressed(exception);
        }
        try {
            clearMapPreviews();
        } catch (RuntimeException exception) {
            if (failure == null) failure = exception;
            else failure.addSuppressed(exception);
        }
        try {
            cleanupDeferredPreviewsOnShutdown();
        } catch (RuntimeException exception) {
            failure = appendFailure(failure, exception);
        }
        if (failure != null) throw failure;
    }

    private void cleanupFailedStartOnShutdown() {
        PendingFailedStartCleanup pending = pendingFailedStartCleanup;
        if (pending == null) return;
        FailedStartCleanupAttempt attempt = attemptFailedStartCleanup(pending);
        if (attempt.complete()) {
            pendingFailedStartCleanup = null;
            return;
        }
        RuntimeException failure = attempt.failure();
        if (failure == null) failure = new IllegalStateException("Failed-start runtime "
            + pending.runtimeMap.runtimeId() + " could not be released during shutdown");
        throw failure;
    }

    public net.minecraft.resources.ResourceKey<net.minecraft.world.level.Level> lobbyDimension() {
        return worldHost.lobby().level().dimension();
    }

    private void releaseMapPreview(UUID playerId) {
        PendingPreview pending = pendingPreviews.get(playerId);
        if (pending != null) throw new IllegalStateException("Map preview is still loading");
        RuntimeMap preview = mapPreviews.get(playerId);
        if (preview == null) return;
        try {
            ServerPlayer player = server.getPlayerList().getPlayer(playerId);
            if (player != null && player.level() == preview.level()) {
                WorldLocation lobby = worldHost.lobby();
                player.setGameMode(GameType.ADVENTURE);
                PlayerPersistenceAnchor.evacuate(player, lobby);
                persistPlayer(player);
            }
            worldHost.release(preview);
            mapPreviews.remove(playerId, preview);
        } catch (RuntimeException failure) {
            mapPreviews.putIfAbsent(playerId, preview);
            throw failure;
        }
    }

    private void persistPlayer(ServerPlayer player) {
        ((net.methanium.veiled.mixin.PlayerListDataAccess) server.getPlayerList())
            .veiled$playerDataStorage().save(player);
    }

    private void deferDisconnectedPreview(UUID playerId) {
        if (pendingPreviews.containsKey(playerId)) cancelledPreviews.add(playerId);
        RuntimeMap preview = mapPreviews.remove(playerId);
        if (preview == null) return;
        RuntimeMap existing = deferredPreviewCleanup.putIfAbsent(preview.runtimeId(), preview);
        if (existing != null && existing != preview) {
            throw new IllegalStateException("Preview runtime cleanup collision: " + preview.runtimeId());
        }
    }

    private int releaseEmptyDeferredPreviews() {
        int released = 0;
        for (RuntimeMap runtime : List.copyOf(deferredPreviewCleanup.values())) {
            if (!runtime.level().players().isEmpty()) continue;
            try {
                worldHost.release(runtime);
                deferredPreviewCleanup.remove(runtime.runtimeId(), runtime);
                released++;
            } catch (RuntimeException failure) {
                net.methanium.veiled.Veiled.LOGGER.error("Could not release deferred preview runtime {}",
                    runtime.runtimeId(), failure);
            }
        }
        return released;
    }

    private int retryDeferredPreviews() {
        int released = 0;
        RuntimeException failure = null;
        for (RuntimeMap runtime : List.copyOf(deferredPreviewCleanup.values())) {
            try {
                evacuatePreviewRuntime(runtime);
                worldHost.release(runtime);
                deferredPreviewCleanup.remove(runtime.runtimeId(), runtime);
                released++;
            } catch (RuntimeException exception) {
                failure = appendFailure(failure, exception);
            }
        }
        if (failure != null) throw failure;
        return released;
    }

    private void cleanupDeferredPreviewsOnShutdown() {
        RuntimeException failure = null;
        for (RuntimeMap runtime : List.copyOf(deferredPreviewCleanup.values())) {
            try {
                evacuatePreviewRuntime(runtime);
                worldHost.release(runtime);
                deferredPreviewCleanup.remove(runtime.runtimeId(), runtime);
            } catch (RuntimeException exception) {
                failure = appendFailure(failure, exception);
            }
        }
        if (failure != null) throw failure;
    }

    private void evacuatePreviewRuntime(RuntimeMap runtime) {
        WorldLocation lobby = worldHost.lobby();
        for (ServerPlayer player : List.copyOf(runtime.level().players())) {
            player.setGameMode(GameType.ADVENTURE);
            PlayerPersistenceAnchor.evacuate(player, lobby);
            persistPlayer(player);
        }
    }

    private void clearMapPreviews() {
        RuntimeException failure = null;
        for (UUID editor : List.copyOf(mapPreviews.keySet())) {
            try {
                releaseMapPreview(editor);
            } catch (RuntimeException exception) {
                if (failure == null) failure = exception;
                else failure.addSuppressed(exception);
            }
        }
        if (failure != null) throw failure;
    }

    public void queuePlayerInitialization(ServerPlayer player) {
        net.methanium.veiled.Veiled.LOGGER.debug(
            "[LOGIN] Queuing Veiled initialization player={} uuid={} tick={}",
            player.getGameProfile().name(), player.getUUID(), server.getTickCount());
        UUID playerId = player.getUUID();
        pendingConnections.put(playerId, server.getTickCount() + 1L);
    }

    private void processPendingConnections(long tick) {
        for (var entry : List.copyOf(pendingConnections.entrySet())) {
            UUID playerId = entry.getKey();
            if (tick < entry.getValue()) continue;
            pendingConnections.remove(playerId);
            ServerPlayer player = server.getPlayerList().getPlayer(playerId);
            if (player == null) continue;
            try {
                initializeConnectedPlayer(player);
            } catch (RuntimeException failure) {
                net.methanium.veiled.Veiled.LOGGER.error(
                    "Veiled post-join initialization failed for {} ({})",
                    player.getGameProfile().name(), player.getUUID(), failure);
                recoverFailedJoin(player, failure);
            }
        }
    }

    private void initializeConnectedPlayer(ServerPlayer player) {
        UUID playerId = player.getUUID();
        JoinState state = waitingRoster.state(playerId);
        boolean before = state.participates(false);
        boolean identityChanged = waitingRoster.remember(playerId, player.getGameProfile().name());
        if (identityChanged) waitingRosterStore.save(waitingRoster);
        boolean after = state.participates(true);
        if (pendingMatchStart == null && session() == null && before != after) markRoleSetupDirty();
        PendingMatchStart pending = pendingMatchStart;
        if (pending != null) {
            GamePlayer pendingPlayer = pending.session().findPlayer(playerId);
            if (pendingPlayer != null) pendingPlayer.setConnected(true);
        }
        net.methanium.veiled.Veiled.LOGGER.debug("[LOGIN] Veiled initialization BEGIN player={} level={}",
            player.getGameProfile().name(), player.level().dimension().identifier());
        synchronizeHands(player);
        GameSession active = session();
        if (active == null) {
            prepareLobbyPlayer(player);
            logPlayerInitialized(player);
            return;
        }
        GamePlayer gamePlayer = active.findPlayer(player.getUUID());
        if (gamePlayer == null) {
            prepareLobbyPlayer(player);
            logPlayerInitialized(player);
            return;
        }
        gamePlayer.setConnected(true);
        try {
            active.restoreMatchState(player.getUUID());
        } catch (RuntimeException failure) {
            gamePlayer.setConnected(false);
            throw failure;
        }
        logPlayerInitialized(player);
    }

    private void logPlayerInitialized(ServerPlayer player) {
        net.methanium.veiled.Veiled.LOGGER.debug("[LOGIN] Veiled initialization END player={} level={}",
            player.getGameProfile().name(), player.level().dimension().identifier());
    }

    private void prepareLobbyPlayer(ServerPlayer player) {
        player.setInvisible(false);
        player.setGlowingTag(false);
        player.setGameMode(GameType.ADVENTURE);
        InventoryPolicy.clear(player);
        PlayerSafetyPolicy.enforce(player);
        WorldLocation lobby = worldHost.lobby();
        MinecraftPlayerAdapter.teleport(player, lobby.level(), lobby.position());
    }

    private void recoverFailedJoin(ServerPlayer player, RuntimeException originalFailure) {
        try {
            prepareLobbyPlayer(player);
        } catch (RuntimeException recoveryFailure) {
            originalFailure.addSuppressed(recoveryFailure);
            net.methanium.veiled.Veiled.LOGGER.error(
                "Could not recover {} to the permanent lobby after join failure",
                player.getGameProfile().name(), recoveryFailure);
            return;
        }
        GameSession active = session();
        if (active == null) return;
        GamePlayer participant = active.findPlayer(player.getUUID());
        if (participant == null) return;
        participant.setConnected(false);
        net.methanium.veiled.Veiled.LOGGER.error(
            "Participant {} is online but match-state restoration failed; they were recovered to the lobby",
            player.getGameProfile().name());
    }

    public void onDisconnectEvent(ServerPlayer player) {
        UUID playerId = player.getUUID();
        pendingConnections.remove(playerId);
        GameSession active = session();
        if (active != null) {
            GamePlayer gamePlayer = active.findPlayer(playerId);
            if (gamePlayer != null) gamePlayer.setConnected(false);
        }
        PendingMatchStart pending = pendingMatchStart;
        if (pending != null) {
            GamePlayer gamePlayer = pending.session().findPlayer(playerId);
            if (gamePlayer != null) gamePlayer.setConnected(false);
        }
        HandState previous = hands.get(playerId);
        hands.clear(playerId);
        if (previous == HandState.UP) pendingHandDownBroadcasts.add(playerId);
        deferDisconnectedPreview(playerId);
        editorWorlds.deferDisconnected(playerId);
        if (active == null && pendingMatchStart == null) {
            JoinState state = waitingRoster.state(playerId);
            if (state.participates(true) != state.participates(false)) markRoleSetupDirty();
        }
    }

    private void processPendingHandCleanup() {
        for (UUID playerId : List.copyOf(pendingHandDownBroadcasts)) {
            pendingHandDownBroadcasts.remove(playerId);
            try {
                broadcastHandState(playerId, HandState.DOWN);
            } catch (RuntimeException failure) {
                net.methanium.veiled.Veiled.LOGGER.error(
                    "Could not publish hand-down state for disconnected player {}", playerId, failure);
            }
        }
    }

    private static RuntimeException appendFailure(RuntimeException current, RuntimeException next) {
        if (next == null) return current;
        if (current == null) return next;
        current.addSuppressed(next);
        return current;
    }

    private void markRoleSetupDirty() {
        if (session() == null) roleSetupDirty = true;
    }
}
