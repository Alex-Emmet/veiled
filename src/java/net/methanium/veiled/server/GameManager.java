package net.methanium.veiled.server;

import java.util.List;
import java.util.UUID;
import java.util.Map;
import java.util.Set;

import net.methanium.veiled.config.WaitingRosterConfigurationEditor;
import net.methanium.veiled.config.ConfigStore;
import net.methanium.veiled.config.GameConfig;
import net.methanium.veiled.config.GameSettingKey;
import net.methanium.veiled.config.WaitingConfig;
import net.methanium.veiled.debug.MatchAuditStore;
import net.methanium.veiled.game.GameSession;
import net.methanium.veiled.game.MatchId;
import net.methanium.veiled.game.ContentCatalog;
import net.methanium.veiled.game.GameState;
import net.methanium.veiled.game.ability.AbilityTarget;
import net.methanium.veiled.game.meeting.HandState;
import net.methanium.veiled.game.role.RosterCounts;
import net.methanium.veiled.game.role.RosterAllocator;
import net.methanium.veiled.game.role.RosterConfigurationValidator;
import net.methanium.veiled.game.role.RosterPlanner;
import net.methanium.veiled.network.payload.RolePoolOperation;
import net.methanium.veiled.server.match.MinecraftPresentation;
import net.methanium.veiled.command.CommandTreeSync;
import net.methanium.veiled.command.CommandCapability;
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
import net.methanium.veiled.world.MinecraftDynamicDimensionBackend;
import net.methanium.veiled.world.MinecraftWorldHost;
import net.methanium.veiled.world.WorldConfigStore;
import net.methanium.veiled.world.WorldHost;
import net.methanium.veiled.world.WorldTemplateStore;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerPlayer;

public final class GameManager {
    final MatchStartupCoordinator startup = new MatchStartupCoordinator(this);
    final MatchShutdownCoordinator shutdown = new MatchShutdownCoordinator(this);
    final WaitingConfigurationCoordinator configuration = new WaitingConfigurationCoordinator(this);
    final PlayerConnectionCoordinator connections = new PlayerConnectionCoordinator(this);
    final MapPreviewCoordinator previews = new MapPreviewCoordinator(this);
    final MapOperationsCoordinator mapOperations = new MapOperationsCoordinator(this);
    final MinecraftServer server;
    final CommandTreeSync commandTreeSync;
    private final CommandVisibilityTracker commandVisibilityTracker = new CommandVisibilityTracker();

    final HandStateService hands = new HandStateService();
    final WaitingRosterStore waitingRosterStore;
    final WaitingRoster waitingRoster;
    final MapRepository maps;
    final MapAdministrationService mapAdmin;
    final MapEditorWorldController editorWorlds;
    final WorldHost worldHost;
    final WorldTemplateStore templateStore;
    final GameSessionFactory sessions;
    final ContentCatalog content;
    final RosterAllocator rosterAllocator;
    final RosterConfigurationValidator rosterConfigurationValidator;
    final WaitingRosterConfigurationEditor rosterEditor;

    public record FailedStartCleanupStatus(MatchId matchId, String runtimeId, int failures,
            long queuedTicks, long nextRetryTicks, String lastFailure) {}
    public record AncillaryCleanupStatus(MatchId matchId, int failures, long queuedTicks,
            long nextRetryTicks, List<String> pendingSteps, String lastFailure) {}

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
        RosterPlanner rosterPlanner = new RosterPlanner(content);
        rosterAllocator = new RosterAllocator(content, rosterPlanner);
        rosterConfigurationValidator = new RosterConfigurationValidator(content, rosterPlanner);
        maps = new MapRepository(new MapStore(net.fabricmc.loader.api.FabricLoader.getInstance()
            .getConfigDir().resolve("veiled").resolve("maps"), validation), validation);
        if (hasPersistedWaitingConfig) configuration.validateWaitingConfiguration(loadedWaiting);
        configuration.waitingConfig = loadedWaiting;
        var worldConfig = WorldConfigStore.load(net.fabricmc.loader.api.FabricLoader.getInstance()
            .getConfigDir().resolve("veiled").resolve("world.properties"), server.overworld());
        var worldRoot = net.fabricmc.loader.api.FabricLoader.getInstance().getGameDir().resolve("veiled-worlds");
        templateStore = new WorldTemplateStore(worldRoot.resolve("templates"));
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
            if (tick % 40 == 0) mapAdmin.refreshWorldValidation();
            startup.finishPendingMatchStart(tick);
            previews.finishPendingPreviews();
            connections.processPendingHandCleanup();
            previews.releaseEmptyDeferredPreviews();
            editorWorlds.releaseEmptyDeferredCleanup();
            connections.processPendingConnections(tick);
            if (tick % INVENTORY_SWEEP_INTERVAL == 0) connections.enforceInventories();
            shutdown.retryFailedStartCleanup(tick);
            shutdown.retryAncillaryShutdowns(tick);
            GameSession active = session();
            if (active == null) {
                configuration.flushRoleSetupChanges();
                return;
            }
            if (!active.finished()) active.tick(tick);
            if (!active.finished() && startup.activeMatch != null) MapBoundaryController.enforce(server, active, startup.activeMatch.runtimeMap());
            if (active.finished()) shutdown.tryFinishAutomatically(active, tick);
        } finally {
            syncCommandVisibility();
        }
    }

    public CommandVisibility commandVisibility() {
        return new CommandVisibility(commandCapabilities());
    }

    public Set<CommandCapability> commandCapabilities() {
        var capabilities = java.util.EnumSet.noneOf(CommandCapability.class);
        boolean waiting = isWaitingOperational();
        var administration = administrationAvailability(null);
        if (waiting) capabilities.add(CommandCapability.CONFIGURE_WAITING);
        if (administration.canStart()) capabilities.add(CommandCapability.START_MATCH);
        if (administration.canStop()) capabilities.add(CommandCapability.STOP_MATCH);
        if (shutdown.hasPendingCleanup()) capabilities.add(CommandCapability.RETRY_CLEANUP);
        if (waiting && mapOperations.hasDeferredMapCleanup()) capabilities.add(CommandCapability.CLEANUP_MAP_RUNTIMES);
        if (mapOperations.canMigrateMapWorldNow()) capabilities.add(CommandCapability.MIGRATE_MAP_WORLD);
        if (mapOperations.canDeleteMapNow()) capabilities.add(CommandCapability.DELETE_MAP);
        if (canForceNightProgress()) capabilities.add(CommandCapability.FORCE_NIGHT);
        if (waiting && configuration.hasRolesToEnable()) capabilities.add(CommandCapability.ENABLE_ROLE);
        if (waiting && configuration.hasRolesToDisable()) capabilities.add(CommandCapability.DISABLE_ROLE);
        if (waiting && configuration.hasGameOverrides()) capabilities.add(CommandCapability.CLEAR_CONFIG);
        if (session() == null) capabilities.add(CommandCapability.INSPECT_START);
        else {
            capabilities.add(CommandCapability.INSPECT_AUDIT);
            switch (session().phase()) {
                case NIGHT_SELECTION, NIGHT_RESOLUTION -> {
                    capabilities.add(CommandCapability.INSPECT_NIGHT);
                    capabilities.add(CommandCapability.SKIP_PHASE);
                }
                case MEETING -> {
                    if (!session().prompts().hasPending()) switch (session().meeting().state()) {
                        case POSITIONING, DISCUSSION, RETURNING_TO_SEATS -> capabilities.add(CommandCapability.SKIP_PHASE);
                        default -> { }
                    }
                }
                case FREE_DAY, RETURN_HOME -> {
                    if (!session().prompts().hasPending()) capabilities.add(CommandCapability.SKIP_PHASE);
                }
                default -> { }
            }
        }
        return Set.copyOf(capabilities);
    }

    void syncCommandVisibility() {
        switch (commandVisibilityTracker.update(commandVisibility())) {
            case NONE -> { }
            case ADMINISTRATORS -> commandTreeSync.refreshAdministrators();
            case ALL_PLAYERS -> commandTreeSync.refreshAll();
        }
    }

    void refreshAllCommandTreesNow() {
        commandVisibilityTracker.reset(commandVisibility());
        commandTreeSync.refreshAll();
    }

    public void startGame() { startup.startGame(); }

    public void setRoleEnabled(String roleId, boolean enabled) { configuration.setRoleEnabled(roleId, enabled); }

    public void setRosterCounts(RosterCounts counts) { configuration.setRosterCounts(counts); }

    public void applyRolePoolOperation(RolePoolOperation operation) { configuration.applyRolePoolOperation(operation); }

    public net.methanium.veiled.network.view.RoleSetupView roleSetupView() { return configuration.roleSetupView(); }

    public java.util.Set<String> configuredRoleIds() { return configuration.configuredRoleIds(); }

    public void toggleHand(UUID playerId, HandState gesture) { connections.toggleHand(playerId, gesture); }

    public HandStateService hands() { return hands; }
    public GameState state() { return session() == null ? GameState.WAITING : GameState.PLAYING; }
    public GameSession session() { return startup.activeMatch == null ? null : startup.activeMatch.session(); }
    public List<net.methanium.veiled.debug.AuditEntry> auditEntries() {
        return session() == null ? List.of() : session().auditEntries();
    }
    public WaitingConfig waitingConfig() { return configuration.waitingConfig(); }

    boolean isWaitingOperational() {
        return session() == null
            && startup.pendingMatchStart == null
            && shutdown.pendingFailedStartCleanup == null;
    }

    public AdministrationAvailability administrationAvailability(UUID administrator) {
        boolean active = session() != null;
        boolean starting = startup.pendingMatchStart != null;
        boolean failedCleanup = shutdown.pendingFailedStartCleanup != null;
        boolean editorOpen = administrator != null && mapAdmin.hasActiveSession(administrator);
        boolean editorLoading = administrator != null && editorWorlds.hasPendingPreparation(administrator);
        boolean operational = isWaitingOperational();
        boolean canStart = operational
            && !mapAdmin.hasActiveSessions()
            && !editorWorlds.hasPendingPreparation()
            && !editorWorlds.hasRegisteredRuntimes()
            && !editorWorlds.hasDeferredCleanup()
            && previews.pendingPreviews.isEmpty()
            && previews.mapPreviews.isEmpty()
            && previews.deferredPreviewCleanup.isEmpty();

        return new AdministrationAvailability(
            operational,
            active,
            starting,
            failedCleanup,
            editorOpen,
            editorLoading,
            editorWorlds.hasDeferredCleanup(),
            canStart,
            shutdown.hasPendingCleanup()
        );
    }

    public List<UUID> lobbyPlayers() { return connections.lobbyPlayers(); }

    public List<UUID> waitingParticipants() { return connections.waitingParticipants(); }

    public JoinState waitingJoinState(UUID playerId) { return connections.waitingJoinState(playerId); }

    public void setWaitingJoinState(UUID playerId, String knownName, JoinState state) { connections.setWaitingJoinState(playerId, knownName, state); }

    public void explicitlyJoin(UUID playerId, String name) { connections.explicitlyJoin(playerId, name); }
    public void explicitlyLeave(UUID playerId, String name) { connections.explicitlyLeave(playerId, name); }
    public void resetJoinState(UUID playerId, String name) { connections.resetJoinState(playerId, name); }

    public List<WaitingRoster.Entry> waitingRosterEntries() { return connections.waitingRosterEntries(); }

    public UUID resolveKnownPlayer(String value) { return connections.resolveKnownPlayer(value); }

    public String knownPlayerName(UUID playerId) { return connections.knownPlayerName(playerId); }

    public record WaitingPlayerStatus(UUID playerId, String name, JoinState state, boolean online, boolean included) {}

    public List<WaitingPlayerStatus> waitingPlayerStatuses() { return connections.waitingPlayerStatuses(); }

    public boolean inventoryRestricted(ServerPlayer player) { return connections.inventoryRestricted(player); }

    public void selectMap(String id) { configuration.selectMap(id); }

    public void applyPreset(String id, int targetPlayerCount) { configuration.applyPreset(id, targetPlayerCount); }

    public void applyPreset(String id) { configuration.applyPreset(id); }

    public void reloadConfig() { configuration.reloadConfig(); }

    public void saveConfig() { configuration.saveConfig(); }

    public MapRepository maps() { return maps; }
    public MapAdministrationService mapAdmin() { return mapAdmin; }

    public boolean hasUsableMapWorld(MapDefinition map) { return mapOperations.hasUsableMapWorld(map); }

    public boolean canOpenMapEditor(MapDefinition map) { return mapOperations.canOpenMapEditor(map); }

    public boolean hasDeferredMapCleanup() { return mapOperations.hasDeferredMapCleanup(); }

    public boolean canForceNightProgress() {
        GameSession active = session();
        if (active == null) return false;
        return switch (active.phase()) {
            case NIGHT_SELECTION -> true;
            case NIGHT_RESOLUTION -> active.prompts().hasPending();
            default -> false;
        };
    }

    public boolean hasRolesToEnable() { return configuration.hasRolesToEnable(); }

    public boolean hasRolesToDisable() { return configuration.hasRolesToDisable(); }

    public boolean hasGameOverrides() { return configuration.hasGameOverrides(); }

    public net.methanium.veiled.map.MapCompatibilityReport analyzeMap(MapDefinition map, int playerCount) { return configuration.analyzeMap(map, playerCount); }

    public GameConfig effectiveGameConfig() { return configuration.effectiveGameConfig(); }

    public net.methanium.veiled.network.view.GameSettingsView gameSettingsView() { return configuration.gameSettingsView(); }

    public void setGameOverride(GameSettingKey key, String raw) { configuration.setGameOverride(key, raw); }

    public void applyGameOverrideChanges(List<net.methanium.veiled.config.GameSettingOverrideChange> changes) { configuration.applyGameOverrideChanges(changes); }

    public void clearGameOverride(GameSettingKey key) { configuration.clearGameOverride(key); }

    public void clearGameOverrides() { configuration.clearGameOverrides(); }

    public void setMapGameDefault(ServerPlayer admin, GameSettingKey key, String raw) { mapOperations.setMapGameDefault(admin, key, raw); }

    public void applyMapGameDefaults(ServerPlayer admin, java.util.Map<GameSettingKey, String> changes) { mapOperations.applyMapGameDefaults(admin, changes); }

    public PlayerPersistenceAnchor permanentPersistenceAnchor() {
        return PlayerPersistenceAnchor.from(worldHost.lobby());
    }

    public void openMapEditor(ServerPlayer editor, String mapId) { mapOperations.openMapEditor(editor, mapId); }
    public void migrateLegacyMap(ServerPlayer administrator, String mapId) { mapOperations.migrateLegacyMap(administrator, mapId); }

    public void createMapEditor(ServerPlayer editor, String mapId, double radius) { mapOperations.createMapEditor(editor, mapId, radius); }
    public void importMapEditor(ServerPlayer editor, String mapId, String directory, double radius) { mapOperations.importMapEditor(editor, mapId, directory, radius); }
    public void cloneMapEditor(ServerPlayer editor, String mapId, String dimension, double radius) { mapOperations.cloneMapEditor(editor, mapId, dimension, radius); }
    public void forkMap(ServerPlayer editor, String sourceId, String targetId) { mapOperations.forkMap(editor, sourceId, targetId); }
    public void saveMapEditor(ServerPlayer editor) { mapOperations.saveMapEditor(editor); }

    public void cancelMapEditor(ServerPlayer editor) { mapOperations.cancelMapEditor(editor); }
    public int cleanupMapRuntimes() { return mapOperations.cleanupMapRuntimes(); }

    public boolean restrictedPlayer(ServerPlayer player) { return connections.restrictedPlayer(player); }

    public void reloadMaps() { mapOperations.reloadMaps(); }

    public boolean canDeleteMapNow() { return mapOperations.canDeleteMapNow(); }

    public void deleteMap(String id) { mapOperations.deleteMap(id); }

    public void gotoMap(UUID playerId, String id) { previews.gotoMap(playerId, id); }

    public void nominate(UUID matchId, UUID nominator, UUID nominee) { requireSession(matchId).nominate(nominator, nominee); }
    public void callEarlyEnd(UUID matchId, UUID caller) { requireSession(matchId).callEarlyEnd(caller); }
    public void selectAbility(UUID matchId, UUID actor, UUID abilityInstance, AbilityTarget target) {
        requireSession(matchId).selectAbility(actor, abilityInstance, target);
    }
    public void clearAbilityDecision(UUID matchId, UUID actor, UUID abilityInstance) {
        requireSession(matchId).clearNightDecision(actor, abilityInstance);
    }

    public void passAbility(UUID matchId, UUID actor, UUID abilityInstance) {
        requireSession(matchId).passAbility(actor, abilityInstance);
    }
    public void answerPrompt(UUID matchId, UUID player, UUID prompt, AbilityTarget target) {
        requireSession(matchId).answerPrompt(player, prompt, target);
    }
    public void skipPrompt(UUID matchId, UUID player, UUID prompt) { requireSession(matchId).skipPrompt(player, prompt); }

    public void skipPhase() {
        requireSession().skipPhase();
    }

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
                int forced = active.prompts().forceResolveAccordingToPolicy();
                if (forced == 0) throw new VeiledOperationException("The prompt recovery policy requires a player choice.");
                active.audit("admin_force_night_prompts", Integer.toString(forced));
            }
            default -> throw new VeiledOperationException("The game is not waiting on night input.");
        }
        active.views().publishAll();
    }

    GameSession requireSession() {
        GameSession active = session();
        if (active == null) throw new GameRuleException("NO_ACTIVE_GAME");
        return active;
    }

    GameSession requireSession(UUID matchId) {
        GameSession active = requireSession();
        if (!active.matchId().value().equals(matchId)) throw new GameRuleException("STALE_MATCH");
        return active;
    }

    public void resynchronize(UUID playerId) {
        if (session() != null) session().views().publish(playerId);
    }

    public void finishSession(GameSession finished) { shutdown.finishSession(finished); }

    public GameStartCheck checkStart() { return startup.checkStart(); }

    public List<String> startErrors() { return startup.startErrors(); }

    void requireWaiting() {
        if (isWaitingOperational()) return;
        if (session() != null) throw new GameRuleException("WAITING_STATE_REQUIRED");
        if (startup.pendingMatchStart != null) throw new VeiledOperationException("A match map is still loading");
        throw new VeiledOperationException(List.of(
            "A failed match startup is still being cleaned up. Runtime: "
                + shutdown.failedStartCleanupStatus().orElseThrow().runtimeId()));
    }

    public java.util.Optional<FailedStartCleanupStatus> failedStartCleanupStatus() { return shutdown.failedStartCleanupStatus(); }

    public List<AncillaryCleanupStatus> ancillaryCleanupStatuses() { return shutdown.ancillaryCleanupStatuses(); }

    public boolean hasPendingCleanup() { return shutdown.hasPendingCleanup(); }

    public int retryCleanupNow() { return shutdown.retryCleanupNow(); }

    public boolean stopGame() { return shutdown.stopGame(); }

    public void shutdown() { shutdown.shutdown(); }

    public net.minecraft.resources.ResourceKey<net.minecraft.world.level.Level> lobbyDimension() {
        return worldHost.lobby().level().dimension();
    }

    public boolean hasMapPreview(UUID playerId) { return previews.hasMapPreview(playerId); }

    public void exitMapPreview(UUID playerId) { previews.exitMapPreview(playerId); }

    public void queuePlayerInitialization(ServerPlayer player) { connections.queuePlayerInitialization(player); }

    public void onDisconnectEvent(ServerPlayer player) { connections.onDisconnectEvent(player); }

}
