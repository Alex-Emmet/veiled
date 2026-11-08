package net.methanium.veiled.server;

import net.methanium.veiled.acoustic.AcousticMode;

import java.util.List;
import java.util.UUID;
import java.util.Map;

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
import net.methanium.veiled.game.role.RosterAnalysisService;
import net.methanium.veiled.game.role.synergy.RoleSynergyQueries;
import net.methanium.veiled.game.role.synergy.RoleSynergyValidator;
import net.methanium.veiled.network.payload.setup.RolePoolOperation;
import net.methanium.veiled.server.match.MinecraftPresentation;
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
import net.methanium.veiled.world.WorldPurpose;
import net.methanium.veiled.world.WorldTemplateStore;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerPlayer;
import net.methanium.veiled.voice.VoicePolicyService;

public final class GameManager {
    private final ServerNextTickQueue nextTick = new ServerNextTickQueue();
    final MatchStartupCoordinator startup = new MatchStartupCoordinator(this);
    final MatchShutdownCoordinator shutdown = new MatchShutdownCoordinator(this);
    final WaitingConfigurationCoordinator configuration = new WaitingConfigurationCoordinator(this);
    final PlayerConnectionCoordinator connections = new PlayerConnectionCoordinator(this);
    final MapPreviewCoordinator previews = new MapPreviewCoordinator(this);
    final MapOperationsCoordinator mapOperations = new MapOperationsCoordinator(this);
    final MinecraftServer server;
    final MatchLocatorPolicy locatorPolicy = new MatchLocatorPolicy();
    private final net.methanium.veiled.server.audience.MatchAudienceService observers = new net.methanium.veiled.server.audience.MatchAudienceService();
    private final PlayerVisibilityService visibility = new PlayerVisibilityService(observers);
    final ObserverCoordinator observerCoordinator = new ObserverCoordinator(this);
    final PlayerTabPresentationService tabs = new PlayerTabPresentationService(this);

    final HandStateService hands = new HandStateService();
    private final net.methanium.veiled.server.item.MatchThrowService itemThrows =
        new net.methanium.veiled.server.item.MatchThrowService();
    final VoicePolicyService voice;
    final WaitingRosterStore waitingRosterStore;
    final WaitingRoster waitingRoster;
    final MapRepository maps;
    final MapAdministrationService mapAdmin;
    final MapEditorWorldController editorWorlds;
    final EditorRuntimeRegistry editorRuntimes;
    final WorldHost worldHost;
    private final net.methanium.veiled.server.lobby.PublicLobbyCoordinator publicLobby;
    private final net.methanium.veiled.server.lobby.LobbyReleaseStore lobbyReleases;
    private final java.nio.file.Path worldConfigPath;
    private final net.methanium.veiled.server.spatial.PlayerSpatialContexts spatialContexts = new net.methanium.veiled.server.spatial.PlayerSpatialContexts();
    private final net.methanium.veiled.server.spatial.PlayerSceneTransitionService scenes;
    private final net.methanium.veiled.tutorial.TutorialService tutorials;
    public net.methanium.veiled.tutorial.TutorialService tutorials() { return tutorials; }
    public boolean eligibleForNextMatch(UUID player) {
        return !tutorials.blocksAdmission(player) && !mapAdmin.hasActiveSession(player) && !previews.hasMapPreview(player);
    }
    public net.methanium.veiled.server.spatial.PlayerSpatialContexts spatialContexts() { return spatialContexts; }
    public net.methanium.veiled.server.lobby.PublicLobbyCoordinator publicLobby() { return publicLobby; }
    public void enterLobby(ServerPlayer player) { scenes.enterLobby(player); }
    public void leaveScene(ServerPlayer player) { scenes.leave(player); }
    public void startPublicLobby() { publicLobby.start(); }
    net.methanium.veiled.server.lobby.LobbyReleaseStore lobbyReleases() { return lobbyReleases; }
    public void createLobbyEditor(ServerPlayer editor, String mapId, double radius) {
        requireWaiting();
        mapOperations.requireNoMapPreview(editor);
        mapOperations.requireUnusedMapId(mapId);
        editorWorlds.createLobby(editor, mapId, radius);
    }
    public java.util.concurrent.CompletableFuture<net.methanium.veiled.server.lobby.LobbyRelease> sealLobbyRelease(String mapId, long revision, String releaseId) {
        requireWaiting();
        var definition = maps.require(mapId);
        if (definition.revision() != revision || definition.kind() != net.methanium.veiled.map.MapKind.LOBBY
                || mapAdmin.hasActiveSessionFor(mapId) || mapSaveTransactions.hasTransactionForMap(mapId))
            throw new IllegalStateException("Seal requires the exact committed lobby publication and a closed workspace");
        var pin = worldHost.artifactPins().pin(definition.worldTemplateId(), definition.artifactRevision());
        return worldHost.submitArtifact(net.methanium.veiled.debug.performance.PerformanceStage.ACOUSTIC_ARTIFACT_WRITE,
            () -> lobbyReleases.seal(releaseId, definition)).whenCompleteAsync((release, failure) -> {
                try { pin.close(); } catch (Exception error) { throw new IllegalStateException("Cannot release temporary lobby pin", error); }
            }, server);
    }
    public java.util.concurrent.CompletableFuture<Void> selectLobbyRelease(String releaseId) {
        return worldHost.submitArtifact(net.methanium.veiled.debug.performance.PerformanceStage.ACOUSTIC_ARTIFACT_READ, () -> {
            var release = lobbyReleases.read(releaseId);
            lobbyReleases.verify(release);
            net.methanium.veiled.server.lobby.PublicLobbyConfig.select(worldConfigPath, releaseId);
            return null;
        });
    }
    public boolean isLobbyLevel(net.minecraft.world.level.Level level) { return publicLobby.owns(level) || previews.compiledRuntime(level) != null; }
    public net.methanium.veiled.server.lobby.PublicLobbyRuntime lobbyRuntime(net.minecraft.world.level.Level level) {
        return publicLobby.readyLobby().filter(lobby -> lobby.prepared().world().level() == level).orElseGet(() -> previews.compiledRuntime(level));
    }
    public void guideToLocation(ServerPlayer player, String location) {
        var runtime = lobbyRuntime(player.level());
        if (runtime == null) throw new IllegalStateException("No compiled lobby or preview is active here");
        runtime.selectLocation(player, location);
    }
    public boolean permitsLobbyChange(net.minecraft.server.level.ServerLevel level, net.minecraft.core.BlockPos pos, net.minecraft.world.level.block.state.BlockState next) {
        var runtime = lobbyRuntime(level);
        return net.methanium.veiled.server.lobby.LobbyInteractionPolicy.permitsChange(runtime, level, pos, next);
    }
    final WorldTemplateStore templateStore;
    final net.methanium.veiled.acoustic.AcousticArtifactStore acousticArtifacts;
    final GameSessionFactory sessions;
    final ContentCatalog content;
    final RosterAllocator rosterAllocator;
    final RosterPlanner rosterPlanner;
    final RosterConfigurationValidator rosterConfigurationValidator;
    final RosterAnalysisService rosterAnalysis;
    final RoleSynergyValidator roleSynergyValidator;
    final WaitingRosterConfigurationEditor rosterEditor;

    public record FailedStartCleanupStatus(MatchId matchId, String runtimeId, int failures,
            long queuedTicks, long nextRetryTicks, String lastFailure) {}
    public record AncillaryCleanupStatus(MatchId matchId, int failures, long queuedTicks,
            long nextRetryTicks, List<String> pendingSteps, String lastFailure) {}

    private static final int INVENTORY_SWEEP_INTERVAL = 20;
    private record ClientAccess(boolean setupAllowed, boolean inventoryRestricted) {}
    private final Map<UUID, ClientAccess> lobbySetupAccess = new java.util.HashMap<>();
    private final CommandVisibilitySynchronizer commandVisibility = new CommandVisibilitySynchronizer();
    private int startCheckTick = Integer.MIN_VALUE;
    private long lifecycleRevision;
    private net.methanium.veiled.network.payload.match.MatchClientLifecycle publishedLifecycle =
        net.methanium.veiled.network.payload.match.MatchClientLifecycle.WAITING;
    private UUID lifecycleMatchId;
    private boolean startReady;
    private record StartCheckInputs(WaitingConfig config, WaitingRoster.Snapshot roster, MapDefinition map) {}
    private StartCheckInputs startCheckInputs;
    private final MapSaveRecovery recovery;
    final net.methanium.veiled.map.MapDeletionTransactionStore deletionTransactions;
    final MapSaveTransactionStore mapSaveTransactions;

    public GameManager(MinecraftServer server) {
        this.server = server;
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
        rosterAnalysis = new RosterAnalysisService(rosterPlanner);
        rosterConfigurationValidator = new RosterConfigurationValidator(content, rosterAnalysis);
        roleSynergyValidator = new RoleSynergyValidator(rosterPlanner, new RoleSynergyQueries(content, rosterPlanner));
        var fabric = net.fabricmc.loader.api.FabricLoader.getInstance();
        java.nio.file.Path gameDir = fabric.getGameDir().toAbsolutePath().normalize();
        java.nio.file.Path configDir = fabric.getConfigDir().toAbsolutePath().normalize();
        String configuredStorage = System.getProperty("veiled.storageRoot");
        java.nio.file.Path storageRoot = configuredStorage == null || configuredStorage.isBlank()
            ? null : java.nio.file.Path.of(configuredStorage).toAbsolutePath().normalize();
        java.nio.file.Path mapsDir = storageRoot == null
            ? configDir.resolve("veiled").resolve("maps") : storageRoot.resolve("maps");
        java.nio.file.Path transactionsDir = storageRoot == null
            ? configDir.resolve("veiled").resolve("map-transactions") : storageRoot.resolve("map-transactions");
        java.nio.file.Path worldRoot = storageRoot == null ? gameDir.resolve("veiled-worlds") : storageRoot.resolve("worlds");
        net.methanium.veiled.Veiled.LOGGER.info("Veiled game directory: {}", gameDir);
        if (storageRoot != null) net.methanium.veiled.Veiled.LOGGER.info("Veiled persistent storage override: {}", storageRoot);
        net.methanium.veiled.Veiled.LOGGER.info("Veiled map metadata: {}", mapsDir);
        net.methanium.veiled.Veiled.LOGGER.info("Veiled world templates: {}", worldRoot.resolve("templates"));
        net.methanium.veiled.Veiled.LOGGER.info("Veiled transaction directory: {}", transactionsDir);
        maps = new MapRepository(new MapStore(mapsDir, validation), validation);
        if (hasPersistedWaitingConfig) configuration.validatePersistedWaitingConfiguration(loadedWaiting);
        configuration.waitingConfig = loadedWaiting;
        worldConfigPath = configDir.resolve("veiled/world.properties");
        var worldConfig = WorldConfigStore.load(worldConfigPath, server.overworld());
        templateStore = new WorldTemplateStore(worldRoot.resolve("templates"));
        acousticArtifacts = new net.methanium.veiled.acoustic.AcousticArtifactStore(worldRoot.resolve("acoustics"));
        mapSaveTransactions = new MapSaveTransactionStore(transactionsDir);
        deletionTransactions = new net.methanium.veiled.map.MapDeletionTransactionStore(transactionsDir.resolve("deletions"));
        net.methanium.veiled.Veiled.LOGGER.info(
            "Map discovery: published={}, drafts={}, legacy={}, problems={}",
            maps.all().size(), maps.validDraftCount(), maps.legacyMaps().size(), maps.loadProblems().size());
        var levelLifecycle = new net.methanium.veiled.world.MinecraftServerLevelLifecycle(server);
        worldHost = new MinecraftWorldHost(server,
            new MinecraftDynamicDimensionBackend(server, levelLifecycle,
                templateStore,
                worldRoot.resolve("runtime")), worldConfig, acousticArtifacts);
        worldHost.recoveryLocation();
        lobbyReleases = new net.methanium.veiled.server.lobby.LobbyReleaseStore(worldRoot.resolveSibling("lobby-releases"),
            worldRoot, templateStore, acousticArtifacts, worldHost.artifactPins());
        recovery = new MapSaveRecovery(maps, templateStore, acousticArtifacts, mapSaveTransactions, worldHost.artifactPins());
        recovery.recover();
        publicLobby = new net.methanium.veiled.server.lobby.PublicLobbyCoordinator(server, worldHost, lobbyReleases,
            net.methanium.veiled.server.lobby.PublicLobbyConfig.load(worldConfigPath));
        if (publicLobby.enabled()) {
            var recovery = worldHost.recoveryLocation();
            recovery.level().getChunk(net.minecraft.util.Mth.floor(recovery.position().x()) >> 4, net.minecraft.util.Mth.floor(recovery.position().z()) >> 4);
            net.methanium.veiled.map.validation.MapWorldValidator.requireSafeStanding(recovery.level(), recovery.position());
        }
        scenes = new net.methanium.veiled.server.spatial.PlayerSceneTransitionService(server, publicLobby, spatialContexts);
        ((MinecraftWorldHost) worldHost).configureScenes(scenes);
        tutorials = new net.methanium.veiled.tutorial.TutorialService(server, worldHost,
            new net.methanium.veiled.tutorial.TutorialProgressStore(configDir.resolve("veiled/tutorial-progress")), spatialContexts,
            player -> startup.pendingMatchStart == null && (session() == null || session().findPlayer(player) == null),
            configuration::markRoleSetupDirty);
        recoverMapDeletions(mapSaveTransactions);
        var playerStorage = ((net.methanium.veiled.mixin.PlayerListDataAccess) server.getPlayerList())
            .veiled$playerDataStorage();
        java.nio.file.Path playerDirectory = ((net.methanium.veiled.mixin.PlayerDataStorageAccess)
            playerStorage).veiled$playerDirectory().toPath();
        int repaired = PlayerDataSafety.repairDirectory(playerDirectory, PlayerPersistenceAnchor.from(worldHost.lobby()));
        if (repaired > 0) {
            net.methanium.veiled.Veiled.LOGGER.warn(
                "Repaired {} player data file(s) that referenced disposable Veiled runtime dimensions", repaired);
        }
        voice = new VoicePolicyService(server, observers);
        sessions = new GameSessionFactory(server, hands, worldHost, MatchAuditStore.defaultStore(), voice, content, rosterAnalysis);
        editorRuntimes = new EditorRuntimeRegistry();
        var editorPublisher = new net.methanium.veiled.network.MapEditorViewPublisher(server, editorRuntimes);
        mapAdmin = new MapAdministrationService(new MapEditorService(maps, editorRuntimes, editorPublisher),
            this::isWaitingOperational);
        editorWorlds = new MapEditorWorldController(server, nextTick, mapAdmin, maps, worldHost,
             new MapRevisionCommitter(worldHost, acousticArtifacts, mapSaveTransactions, server,
                recovery::recover,
                definition -> definition.equals(maps.getEditable(definition.id()))), editorRuntimes);
    }

    private void recoverMapDeletions(MapSaveTransactionStore saveTransactions) {
        java.util.List<net.methanium.veiled.map.MapDeletionTransaction> deletions;
        try { deletions = deletionTransactions.loadAll(); }
        catch (RuntimeException failure) {
            net.methanium.veiled.Veiled.LOGGER.error(
                "Map deletion recovery is blocked. Tombstones and artifacts were retained", failure);
            return;
        }
        MapSaveTransactionStore.LoadReport saveJournal;
        try { saveJournal = saveTransactions.loadReport(); }
        catch (RuntimeException failure) {
            net.methanium.veiled.Veiled.LOGGER.error(
                "Map deletion cleanup is blocked because the save journal cannot be inspected; tombstones were retained",
                failure);
            return;
        }
        for (var deletion : deletions) {
            boolean quarantined = deletion.quarantineId() != null
                && maps.deletionQuarantineExists(deletion.mapId(), deletion.quarantineId());
            if (deletion.stage() == net.methanium.veiled.map.MapDeletionTransaction.Stage.PREPARED) {
                boolean metadataPresent = maps.metadataDirectoryExists(deletion.mapId());
                if (deletion.quarantineId() == null) {
                    if (metadataPresent) {
                        deletionTransactions.delete(deletion.mapId());
                        continue;
                    }
                    net.methanium.veiled.Veiled.LOGGER.error(
                        "Legacy map deletion {} has no recovery identity and missing metadata; retaining its tombstone",
                        deletion.mapId());
                    continue;
                }
                if (metadataPresent && !quarantined) {
                    deletionTransactions.delete(deletion.mapId());
                    continue;
                }
                if (metadataPresent || !quarantined) {
                    net.methanium.veiled.Veiled.LOGGER.error(
                        "Map deletion {} has an ambiguous metadata move; retaining its tombstone",
                        deletion.mapId());
                    continue;
                }
                deletion = new net.methanium.veiled.map.MapDeletionTransaction(deletion.mapId(),
                    deletion.templateId(), deletion.artifactRevisions(),
                    net.methanium.veiled.map.MapDeletionTransaction.Stage.METADATA_REMOVED,
                    deletion.quarantineId());
                deletionTransactions.save(deletion);
            }
            if (!maps.loadProblems().isEmpty()) {
                net.methanium.veiled.Veiled.LOGGER.error(
                    "Cannot clean deleted map {} while map-loading problems remain", deletion.mapId());
                continue;
            }
            if (!saveJournal.problems().isEmpty()) {
                net.methanium.veiled.Veiled.LOGGER.error(
                    "Cannot clean deleted map {} while the save transaction journal has unreadable entries",
                    deletion.mapId());
                continue;
            }
            String deletionTemplateId = deletion.templateId();
            boolean referenced = worldHost.artifactPins().references(deletion.templateId()) || maps.referencesTemplate(deletion.templateId())
                || saveJournal.transactions().stream().anyMatch(transaction -> transaction.templateId().equals(deletionTemplateId));
            if (referenced) {
                net.methanium.veiled.Veiled.LOGGER.error(
                    "Cannot clean deleted map {} because template {} remains referenced", deletion.mapId(), deletion.templateId());
                continue;
            }
            boolean cleanupFailed = false;
            for (long revision : deletion.artifactRevisions()) {
                try {
                    templateStore.delete(deletion.templateId(), revision);
                    templateStore.matchVariants().delete(deletion.templateId(), revision);
                    acousticArtifacts.delete(deletion.templateId(), revision);
                    acousticArtifacts.navigationArtifacts().delete(deletion.templateId(), revision);
                    worldHost.invalidatePublishedAcoustics(deletion.templateId(), revision);
                } catch (RuntimeException failure) {
                    net.methanium.veiled.Veiled.LOGGER.error("Could not finish map deletion cleanup for {}@{}",
                        deletion.templateId(), revision, failure);
                    cleanupFailed = true;
                    break;
                }
            }
            if (!cleanupFailed) {
                try {
                    if (deletion.quarantineId() != null)
                        maps.removeDeletionQuarantine(deletion.mapId(), deletion.quarantineId());
                    deletionTransactions.delete(deletion.mapId());
                } catch (RuntimeException failure) {
                    net.methanium.veiled.Veiled.LOGGER.error(
                        "Could not remove quarantined metadata for deleted map {}", deletion.mapId(), failure);
                }
            }
        }
    }

    public void tick() {
        long tick = server.getTickCount();
        itemThrows.cleanup(session(), tick);
        lobbyCartography.tick();
        worldHost.tick();
        publicLobby.tick();
        publicLobby.readyLobby().ifPresent(tutorials::tick);
        scenes.tick();
        mapAdmin.tickWorldBrush();
            editorWorlds.tick();
            if (tick % 40 == 0) mapAdmin.refreshWorldValidation();
            startup.finishPendingMatchStart(tick);
            previews.finishPendingPreviews();
            connections.processPendingHandCleanup();
            previews.releaseEmptyDeferredPreviews();
            editorWorlds.releaseEmptyDeferredCleanup();
             connections.processPendingConnections(tick);
             observerCoordinator.tick();
            publishChangedLobbySetupAccess();
            if (tick % INVENTORY_SWEEP_INTERVAL == 0) connections.enforceInventories();
            shutdown.retryFailedStartCleanup(tick);
            shutdown.retryDetachedCleanups(tick);
            shutdown.retryWaitingPublication();
            GameSession active = session();
            if (active == null) {
                publishLifecycle(net.methanium.veiled.network.payload.match.MatchClientLifecycle.WAITING, lifecycleMatchId);
                if (tick % 200 == 0) verifyWaitingOwnership("waiting");
                configuration.flushRoleSetupChanges();
                if (isWaitingOperational() && tick % 20 == 0) configuration.publishMatchSetup();
                commandVisibility.synchronize(server);
                return;
            }
            if (!active.finished()) active.tick(tick);
            var lifecycle = active.finished()
                ? net.methanium.veiled.network.payload.match.MatchClientLifecycle.RETURNING_TO_LOBBY
                : active.phase() == net.methanium.veiled.game.MatchPhase.GAME_END
                    ? net.methanium.veiled.network.payload.match.MatchClientLifecycle.GAME_END
                    : net.methanium.veiled.network.payload.match.MatchClientLifecycle.ACTIVE;
            publishLifecycle(lifecycle, active.matchId().value());
            if (startup.activeMatch.portalStates() != null) {
                startup.activeMatch.portalStates().synchronize(active.phase());
                startup.activeMatch.portalStates().reconcilePhysicalStates();
            }
            if (startup.activeMatch.portalAccess() != null)
                startup.activeMatch.portalAccess().synchronize(startup.activeMatch.portalStates(), active.phase());
            if (!active.finished() && startup.activeMatch != null) MapBoundaryController.enforce(server, active, startup.activeMatch.runtimeMap());
            AcousticMode acousticMode = switch (active.phase()) {
                case NIGHT_SELECTION, NIGHT_RESOLUTION -> AcousticMode.NIGHT;
                default -> AcousticMode.DAY;
            };
            tickAcoustics(acousticMode);
        if (active.finished()) shutdown.tryFinishAutomatically(active, tick);
        commandVisibility.synchronize(server);
    }

    public void startGame() { startup.startGame(); }

    public net.methanium.veiled.server.audience.MatchAudienceService observers() { return observers; }
    public PlayerVisibilityService visibility() { return visibility; }
    public boolean observerEvacuationPending(UUID id) { return observerCoordinator.pendingEvacuation(id); }
    public void observe(ServerPlayer player, net.methanium.veiled.server.audience.ObserverMode mode) { observerCoordinator.observe(player, mode); }
    public void leaveObservation(ServerPlayer player) { observerCoordinator.leave(player); }
    public boolean isActiveMatchLevel(net.minecraft.world.level.Level level) {
        return startup.activeMatch != null && startup.activeMatch.runtimeMap().level() == level;
    }

    private void tickAcoustics(AcousticMode mode) {
        startup.activeMatch.runtime().acoustics().tick(session().players().stream()
            .map(player -> server.getPlayerList().getPlayer(player.id())).filter(java.util.Objects::nonNull).toList(),
            observerCoordinator.players(net.methanium.veiled.server.audience.ObserverMode.NORMAL),
            observerCoordinator.players(net.methanium.veiled.server.audience.ObserverMode.ADMIN), mode);
    }

    void refreshObserverVoice() {
        if (startup.activeMatch == null) return;
        net.methanium.veiled.server.spatial.VoiceRoutingRegistry.forServer(server).synchronize(
            startup.activeMatch.runtime().acoustics().contextId(),
            session().players().stream().map(player -> server.getPlayerList().getPlayer(player.id()))
                .filter(java.util.Objects::nonNull).filter(player -> isActiveMatchLevel(player.level())).toList(),
            observerCoordinator.players(net.methanium.veiled.server.audience.ObserverMode.NORMAL),
            observerCoordinator.players(net.methanium.veiled.server.audience.ObserverMode.ADMIN));
    }
    public void matchClientReady(UUID player, UUID match, long token) { startup.clientReady(player, match, token); }
    public void requestNavigationGraph(ServerPlayer player, UUID context, long sequence, String hash) {
        if (!spatialContexts.matches(player, new net.methanium.veiled.spatial.SpatialContextId(context), sequence)) return;
        if (previews.requestNavigation(player, context, sequence, hash)) return;
        var lobby = publicLobby.readyLobby().orElse(null);
        if (lobby != null && lobby.prepared().acoustics().contextId().value().equals(context)) {
            lobby.requestNavigation(player, context, sequence, hash);
            return;
        }
        var active = session();
        if (active != null && active.findPlayer(player.getUUID()) != null
                 && active.host() instanceof net.methanium.veiled.server.match.MinecraftMatchHost host)
            host.requestNavigationGraph(player, context, sequence, hash);
    }
    public void requestCartography(UUID player, UUID match, String hash) {
        lobbyCartography.request(player, match, hash);
    }
    public void requestLiveCartography(ServerPlayer player, UUID context, long sequence, String hash) {
        if (!spatialContexts.matches(player, new net.methanium.veiled.spatial.SpatialContextId(context), sequence)) return;
        if (previews.requestCartography(player, context, sequence, hash)) return;
        var lobby = publicLobby.readyLobby().orElse(null);
        if (lobby != null && lobby.prepared().acoustics().contextId().value().equals(context)) {
            lobby.requestCartography(player, context, sequence, hash);
            return;
        }
        if (session() != null && session().findPlayer(player.getUUID()) != null
                && session().host() instanceof net.methanium.veiled.server.match.MinecraftMatchHost host)
            host.requestCartography(player, context, sequence, hash);
    }
    public net.methanium.veiled.debug.performance.PerformanceRegistry performance() {
        return net.methanium.veiled.debug.performance.PerformanceRegistry.shared;
    }
    public java.util.concurrent.CompletableFuture<java.nio.file.Path> exportPerformance(
            net.methanium.veiled.debug.performance.PerformanceSnapshot snapshot) {
        var directory = net.fabricmc.loader.api.FabricLoader.getInstance().getGameDir().resolve("debug/veiled/performance");
        return worldHost.submitArtifact(net.methanium.veiled.debug.performance.PerformanceStage.DEFERRED_CLEANUP,
            () -> net.methanium.veiled.debug.performance.PerformanceReportWriter.write(directory, snapshot));
    }
    public void startGame(UUID initiatedBy) { startup.startGame(initiatedBy); }

    public boolean mayUseMatchPortal(ServerPlayer player, net.minecraft.server.level.ServerLevel level,
            net.minecraft.core.BlockPos pos) {
        return mayUseMatchPortal(player, level, pos, player.position());
    }

    public boolean mayUseMatchPortal(ServerPlayer player, net.minecraft.server.level.ServerLevel level,
            net.minecraft.core.BlockPos pos, net.minecraft.world.phys.Vec3 openingPosition) {
        var decision = portalInteractionDecision(player, level, pos, openingPosition);
        return decision == net.methanium.veiled.acoustic.access.PortalInteractionDecision.ALLOW
            || decision == net.methanium.veiled.acoustic.access.PortalInteractionDecision.UNRESTRICTED;
    }

    public net.methanium.veiled.acoustic.access.PortalInteractionDecision portalInteractionDecision(
            ServerPlayer player, net.minecraft.server.level.ServerLevel level, net.minecraft.core.BlockPos pos) {
        return portalInteractionDecision(player, level, pos, player.position());
    }

    public net.methanium.veiled.acoustic.access.PortalInteractionDecision portalInteractionDecision(
            ServerPlayer player, net.minecraft.server.level.ServerLevel level, net.minecraft.core.BlockPos pos,
            net.minecraft.world.phys.Vec3 openingPosition) {
        var active = startup.activeMatch;
        if (active == null || active.session().finished()
                || active.runtime().world().level() != level || active.portalAccess() == null)
            return net.methanium.veiled.acoustic.access.PortalInteractionDecision.UNRESTRICTED;
        if (active.portalStates() != null && active.portalStates().isNightLocked(pos))
            return net.methanium.veiled.acoustic.access.PortalInteractionDecision.NIGHT_LOCKED;
        if (active.session().phase() != net.methanium.veiled.game.MatchPhase.FREE_DAY)
            return net.methanium.veiled.acoustic.access.PortalInteractionDecision.UNRESTRICTED;
        if (!active.portalAccess().isProtectedBoundary(pos))
            return net.methanium.veiled.acoustic.access.PortalInteractionDecision.UNRESTRICTED;
        boolean allowed = active.portalStates() != null
            ? active.portalStates().mayOperate(player, pos, openingPosition, active.portalAccess())
            : active.portalAccess().mayOperate(player, pos, openingPosition);
        return allowed ? net.methanium.veiled.acoustic.access.PortalInteractionDecision.ALLOW
            : net.methanium.veiled.acoustic.access.PortalInteractionDecision.ACCESS_DENIED;
    }

    public boolean knockOnMatchDoor(ServerPlayer player, net.minecraft.core.BlockPos pos) {
        if (observers.observing(player.getUUID())) return false;
        var active = startup.activeMatch;
        if (active == null || active.session().finished() || active.portalAccess() == null
                || active.runtime().world().level() != player.level()
                || !player.isWithinBlockInteractionRange(pos, 0.0)) return false;
        return active.portalAccess().knock(player, pos);
    }

    public net.minecraft.world.InteractionResult operateMatchPortal(ServerPlayer player,
            net.minecraft.server.level.ServerLevel level, net.minecraft.world.phys.BlockHitResult hit) {
        var active = startup.activeMatch;
        if (active == null || active.session().finished() || active.runtimeMap().level() != level
                || active.portalStates() == null || active.portalAccess() == null)
            return net.minecraft.world.InteractionResult.PASS;
        return active.portalStates().operate(player, hit, active.portalAccess());
    }

    public net.minecraft.world.InteractionResult useMatchDoorTool(ServerPlayer player,
            net.minecraft.server.level.ServerLevel level, net.minecraft.world.InteractionHand hand,
            net.minecraft.world.phys.BlockHitResult hit) {
        var active = startup.activeMatch;
        return net.methanium.veiled.server.item.DoorToolService.use(player, level, hand, hit,
            active == null ? null : active.session(), active == null ? null : active.portalStates(),
            active == null ? null : active.portalAccess(), active == null ? null : active.runtimeMap().level());
    }

    public java.util.Optional<net.methanium.veiled.world.MatchPreparationProgress> matchPreparationProgress() {
        return startup.pendingMatchStart == null ? java.util.Optional.empty()
            : java.util.Optional.of(startup.pendingMatchStart.progress());
    }

    public List<String> memoryDiagnostics() {
        List<String> lines = new java.util.ArrayList<>(net.methanium.veiled.debug.MemoryDiagnostics.jvmLines());
        var worlds = worldHost.diagnostics();
        var backend = worlds.backend();
        var editors = editorWorlds.diagnostics();
        var preview = previews.diagnostics();
        lines.add("match active=" + (session() != null) + ", pending-start=" + (startup.pendingMatchStart != null)
            + ", failed-start-cleanup=" + (shutdown.pendingFailedStartCleanup != null));
        lines.add("shutdown detached-cleanups=" + shutdown.pendingDetachedCleanupCount());
        matchPreparationProgress().ifPresent(progress -> lines.add("match preparation stage=" + progress.stage()
            + ", progress=" + progress.completed() + "/" + progress.total() + ", detail=" + progress.detail()));
        lines.add("world-host leases=" + worlds.leases() + ", match=" + worlds.matchLeases()
            + ", editor=" + worlds.editorLeases() + ", preview=" + worlds.previewLeases() + ", lobby=" + worlds.lobbyLeases()
            + ", preparation=" + worlds.preparationLeases());
        lines.add("acoustic jobs=" + worlds.acousticJobs() + ", cache=" + worlds.acousticCache());
        lines.add("backend active=" + backend.activeRuntimes() + ", preparing=" + backend.preparingRuntimes()
            + ", snapshots=" + backend.sourceSnapshots() + ", registered-runtime-levels="
             + backend.registeredRuntimeLevels() + ", released-awaiting-gc=" + backend.releasedAwaitingCollection());
        lines.add("backend recovery=" + backend.recoveryState() + ", map-recovery=" + recovery.report());
        if (session() != null) {
            var resolution = session().resolution();
            lines.add("resolution state=" + resolution.status() + ", batches=" + resolution.pendingBatches()
                + ", events=" + resolution.cascadeEvents() + ", candidates=" + resolution.cascadeCandidates()
                + ", failure=" + resolution.failure());
            lines.add("views " + session().views().diagnostics());
        }
        lines.add("editor pending=" + editors.pending() + ", active=" + editors.active() + ", deferred=" + editors.deferred());
        lines.addAll(editorWorlds.saveDiagnostics());
        lines.add("preview pending=" + preview.pending() + ", active=" + preview.active()
            + ", deferred=" + preview.deferred() + ", cancelled=" + preview.cancelled());
        lines.add("next-tick queued=" + queuedNextTickTasks());
        for (var runtime : backend.runtimes()) {
            lines.add("runtime " + runtime.id() + " state=" + runtime.releaseState() + ", players=" + runtime.players()
                + ", loaded-chunks=" + runtime.loadedChunks() + ", active-tickets=" + runtime.activeTickets());
        }
        return List.copyOf(lines);
    }

    void verifyWaitingOwnership(String reason) {
        if (!net.methanium.veiled.debug.MemoryDiagnostics.enabled() || !isWaitingOperational()) return;
        var diagnostics = worldHost.diagnostics();
        if (diagnostics.matchLeases() != 0) {
            net.methanium.veiled.Veiled.LOGGER.error("[MEM] {}: waiting state still owns {} match runtime(s)",
                reason, diagnostics.matchLeases());
        }
        var backend = diagnostics.backend();
        if (backend.registeredRuntimeLevels() != backend.activeRuntimes()) {
            net.methanium.veiled.Veiled.LOGGER.error(
                "[MEM] {}: backend active runtime count {} differs from registered runtime-level count {}",
                reason, backend.activeRuntimes(), backend.registeredRuntimeLevels());
        }
        if (diagnostics.preparationLeases() != 0 && diagnostics.leases() == 0) {
            net.methanium.veiled.Veiled.LOGGER.error("[MEM] {}: {} preparation lease(s) exist without world leases",
                reason, diagnostics.preparationLeases());
        }
    }

    public void setRoleEnabled(String roleId, boolean enabled) { configuration.setRoleEnabled(roleId, enabled); }

    public void setRosterCounts(RosterCounts counts) { configuration.setRosterCounts(counts); }

    public void applyRolePoolOperation(RolePoolOperation operation) { configuration.applyRolePoolOperation(operation); }

    public net.methanium.veiled.network.view.RosterSetupView rosterSetupView() { return configuration.rosterSetupView(); }

    public java.util.Set<String> configuredRoleIds() { return configuration.configuredRoleIds(); }

    public void toggleHand(UUID playerId, HandState gesture) { connections.toggleHand(playerId, gesture); }

    public HandStateService hands() { return hands; }
    public net.methanium.veiled.server.item.MatchThrowService itemThrows() { return itemThrows; }
    public VoicePolicyService voice() { return voice; }
    public GameState state() { return session() == null ? GameState.WAITING : GameState.PLAYING; }
    public GameSession session() { return startup.activeMatch == null ? null : startup.activeMatch.session(); }
    public List<net.methanium.veiled.debug.AuditEntry> auditEntries() {
        return session() == null ? List.of() : session().auditEntries();
    }
    public WaitingConfig waitingConfig() { return configuration.waitingConfig(); }
    private final UpcomingMatchCartography lobbyCartography = new UpcomingMatchCartography(this);

    boolean isWaitingOperational() {
        return session() == null
            && startup.pendingMatchStart == null
            && shutdown.pendingFailedStartCleanup == null;
    }

    public boolean canOpenLobbySetup(ServerPlayer player) {
        return VeiledPermissions.canAdminister(player.createCommandSourceStack())
            && isWaitingOperational() && player.level() == publicLobby.currentDestination().level()
            && !mapAdmin.hasActiveSession(player.getUUID());
    }

    private void publishChangedLobbySetupAccess() {
        var online = new java.util.HashSet<UUID>();
        for (ServerPlayer player : server.getPlayerList().getPlayers()) {
            UUID id = player.getUUID();
            online.add(id);
            ClientAccess current = new ClientAccess(canOpenLobbySetup(player), inventoryRestricted(player));
            ClientAccess previous = lobbySetupAccess.put(id, current);
            if (!current.equals(previous)) net.fabricmc.fabric.api.networking.v1.ServerPlayNetworking.send(
                player, new net.methanium.veiled.network.payload.setup.LobbySetupAccessPayload(
                    current.setupAllowed(), current.inventoryRestricted()));
        }
        lobbySetupAccess.keySet().retainAll(online);
    }

    public void sendSetupSnapshot(ServerPlayer player) {
        if (!canOpenLobbySetup(player)) throw new IllegalStateException("Match setup is not available");
        net.fabricmc.fabric.api.networking.v1.ServerPlayNetworking.send(player,
            new net.methanium.veiled.network.payload.setup.RosterSetupPayload(rosterSetupView(), false));
        if (waitingConfig().mapId() != null && maps.get(waitingConfig().mapId()) != null) {
            net.fabricmc.fabric.api.networking.v1.ServerPlayNetworking.send(player,
                new net.methanium.veiled.network.payload.setup.GameSettingsPayload(gameSettingsView(), false));
        }
        net.fabricmc.fabric.api.networking.v1.ServerPlayNetworking.send(player,
            new net.methanium.veiled.network.payload.setup.MatchSetupPayload(matchSetupView(), false));
    }

    public AdministrationAvailability administrationAvailability(UUID administrator) {
        boolean active = session() != null;
        boolean starting = startup.pendingMatchStart != null;
        boolean failedCleanup = shutdown.pendingFailedStartCleanup != null;
        boolean editorOpen = administrator != null && mapAdmin.hasActiveSession(administrator);
        var workspace = administrator == null ? null : mapAdmin.workspaceFor(administrator);
        boolean editorLoading = administrator != null && editorWorlds.hasPendingPreparation(administrator);
        boolean operational = isWaitingOperational();
        boolean canStart = operational
            && !mapAdmin.hasActiveSessions()
            && !editorWorlds.hasPendingPreparation()
            && !editorWorlds.hasRegisteredRuntimes()
            && !editorWorlds.hasDeferredCleanup()
            && previews.pendingPreviews.isEmpty()
            && previews.mapPreviews.isEmpty()
            && previews.deferredPreviewCleanup.isEmpty()
            && !shutdown.hasPendingCleanup();
        if (canStart) {
            var map = waitingConfig().mapId() == null ? null : maps.get(waitingConfig().mapId());
            var inputs = new StartCheckInputs(waitingConfig(), connections.waitingRosterSnapshot(), map);
            // Configuration and roster edits invalidate immediately. Refresh external artifacts once a second.
            if (!inputs.equals(startCheckInputs) || server.getTickCount() - startCheckTick >= 20) {
                boolean templateAvailable = map != null
                    && worldHost.templateState(map) == net.methanium.veiled.world.WorldState.AVAILABLE;
                startReady = templateAvailable && checkStart().ready();
                startCheckInputs = inputs;
                startCheckTick = server.getTickCount();
            }
        } else {
            startCheckInputs = null;
        }

        return new AdministrationAvailability(
            operational,
            active,
            starting,
            failedCleanup,
            editorOpen,
            editorLoading,
            editorWorlds.hasDeferredCleanup(),
            canStart && startReady,
            shutdown.hasPendingCleanup(),
            workspace == null ? null : workspace.state(),
            administrator != null && previews.mapPreviews.containsKey(administrator),
            administrator != null && previews.pendingPreviews.containsKey(administrator)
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

    public int waitingPlayerCount() {
        return (int) waitingPlayerStatuses().stream().filter(status -> status.online() && status.included()).count();
    }

    public boolean canModifyEditorWorld(ServerPlayer player) {
        var runtime = editorRuntimes.get(player.getUUID());
        return runtime != null && runtime.purpose() == WorldPurpose.EDIT
            && player.level() == runtime.level() && mapAdmin.hasActiveSession(player.getUUID());
    }

    public boolean inventoryRestricted(ServerPlayer player) {
        if (observers.ordinaryObserver(player.getUUID())) return true;
        if (ObserverInteractionPolicy.administrator(player, this)) return false;
        return !canModifyEditorWorld(player) && connections.inventoryRestricted(player);
    }

    public boolean canModifyWorld(ServerPlayer player) {
        if (isLobbyLevel(player.level())) return false;
        if (net.methanium.veiled.map.EditorWorldMutationTracker.protectedForSave(player.level())) return false;
        if (isActiveMatchLevel(player.level())) return ObserverInteractionPolicy.administrator(player, this);
        return canModifyEditorWorld(player) || !connections.veiledParticipant(player);
    }

    public void markEditorWorldChanged(ServerPlayer player) { editorRuntimes.markWorldChanged(player.getUUID()); }

    public void invalidateEditorAcoustics(ServerPlayer player) {
        if (!canModifyEditorWorld(player))
            throw VeiledOperationException.translated("error.veiled.map.editor_world_required");
        var runtime = editorRuntimes.requireCurrent(player);
        mapAdmin.workspaceFor(player.getUUID()).requireEditable();
        editorRuntimes.markWorldChanged(player.getUUID());
        worldHost.invalidateEditorAcoustics(runtime.runtimeId());
    }

    public java.util.concurrent.CompletableFuture<List<String>> inspectEditorAcoustics(ServerPlayer player) {
        return compileCurrentEditorAcoustics(player).thenApply(topology ->
            AcousticDiagnostics.inspectEditor(mapAdmin.status(player.getUUID()).definition(), topology, player.blockPosition()));
    }

    public java.util.concurrent.CompletableFuture<Void> showEditorRoom(ServerPlayer player) {
        var selectedPosition = player.blockPosition().immutable();
        return compileCurrentEditorAcoustics(player).thenAccept(topology -> {
            int rendered = net.methanium.veiled.acoustic.AcousticEditorTools.showRoom(player, topology, selectedPosition);
            player.sendSystemMessage(net.minecraft.network.chat.Component.translatable(
                "command.veiled.map.acoustic.room_rendered", rendered));
        });
    }

    public java.util.concurrent.CompletableFuture<net.methanium.veiled.map.VerticalPlayBounds> fitEditorVerticalBounds(ServerPlayer player) {
        return compileCurrentEditorAcoustics(player).thenApply(topology ->
            net.methanium.veiled.acoustic.AcousticEditorTools.fitVerticalBounds(mapAdmin.status(player.getUUID()).definition(), topology));
    }

    private java.util.concurrent.CompletableFuture<net.methanium.veiled.acoustic.AcousticTopology> compileCurrentEditorAcoustics(ServerPlayer player) {
        if (!canModifyEditorWorld(player)) throw VeiledOperationException.translated("error.veiled.map.editor_world_required");
        var runtime = editorRuntimes.requireCurrent(player);
        var status = mapAdmin.status(player.getUUID());
        if (status == null) throw VeiledOperationException.translated("error.veiled.map.no_active_editor_session");
        long draftRevision = status.draftRevision();
        long worldRevision = editorRuntimes.worldRevision(player.getUUID());
        var definition = status.definition();
        var key = net.methanium.veiled.acoustic.AcousticCompilationKey.editor(runtime.runtimeId(), draftRevision, worldRevision);
        return worldHost.compileEditorAcoustics(runtime, definition, key).thenApply(topology -> {
            var current = mapAdmin.status(player.getUUID());
            if (current == null || !current.sessionId().equals(status.sessionId())
                    || editorRuntimes.get(player.getUUID()) != runtime || current.draftRevision() != draftRevision
                    || editorRuntimes.worldRevision(player.getUUID()) != worldRevision) {
                throw VeiledOperationException.translated("error.veiled.map.stale_while_inspecting");
            }
            if (!canModifyEditorWorld(player)) throw VeiledOperationException.translated("error.veiled.map.editor_world_required");
            return topology;
        });
    }
    public List<String> acousticDistanceDiagnostics(ServerPlayer speaker, ServerPlayer listener) {
        return AcousticDiagnostics.distance(this, speaker, listener);
    }
    public List<String> voiceRoutingDiagnostics() { return AcousticDiagnostics.voiceRouting(); }

    public void selectMap(String id) { configuration.selectMap(id); }
    public void selectMap(String id, boolean clearOverrides) { configuration.selectMap(id, clearOverrides); }
    public net.methanium.veiled.network.view.MatchSetupView matchSetupView() { return configuration.matchSetupView(); }

    public void applyPreset(String id, int targetPlayerCount) { configuration.applyPreset(id, targetPlayerCount); }

    public void applyPreset(String id) { configuration.applyPreset(id); }

    public void reloadConfig() { configuration.reloadConfig(); }

    public void saveConfig() { configuration.saveConfig(); }

    public MapRepository maps() { return maps; }
    public MapAdministrationService mapAdmin() { return mapAdmin; }

    public boolean canReloadMaps() { return mapOperations.canReloadMaps(); }

    public boolean hasUsableMapWorld(MapDefinition map) {
        return !recovery.blocksMap(map.id()) && mapOperations.hasUsableMapWorld(map);
    }

    public net.methanium.veiled.world.WorldState mapWorldState(MapDefinition map,
            net.methanium.veiled.world.WorldPurpose purpose) {
        return worldHost.templateState(map, purpose);
    }

    public net.methanium.veiled.world.WorldTemplateStore.TemplateValidation validateMapTemplate(MapDefinition map) {
        return templateStore.validate(map.worldTemplateId(), map.artifactRevision(), true);
    }

    public String mapRecoveryProblem(String mapId) {
        return recovery.report().blockedMaps().get(mapId);
    }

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
    public void setGameOverride(String id, String raw) { configuration.setGameOverride(id, raw); }

    public void applyGameOverrideChanges(List<net.methanium.veiled.config.GameSettingOverrideChange> changes) { configuration.applyGameOverrideChanges(changes); }
    public void applyGameSettingChanges(List<net.methanium.veiled.network.payload.setup.ApplyGameSettingOverridesPayload.Change> changes) { configuration.applyGameSettingChanges(changes); }

    public void clearGameOverride(GameSettingKey key) { configuration.clearGameOverride(key); }
    public void clearGameOverride(String id) { configuration.clearGameOverride(id); }

    public void clearGameOverrides() { configuration.clearGameOverrides(); }

    public void setMapGameDefault(ServerPlayer admin, GameSettingKey key, String raw) { mapOperations.setMapGameDefault(admin, key, raw); }
    public void setMapGameDefault(ServerPlayer admin, String id, String raw) { mapOperations.setMapGameDefault(admin, id, raw); }

    public void applyMapGameDefaults(ServerPlayer admin, java.util.Map<GameSettingKey, String> changes) { mapOperations.applyMapGameDefaults(admin, changes); }

    public PlayerPersistenceAnchor permanentPersistenceAnchor() {
        return PlayerPersistenceAnchor.from(worldHost.recoveryLocation());
    }

    public void openMapEditor(ServerPlayer editor, String mapId) { mapOperations.openMapEditor(editor, mapId); }
    public void migrateLegacyMap(ServerPlayer administrator, String mapId) { mapOperations.migrateLegacyMap(administrator, mapId); }

    public void createMapEditor(ServerPlayer editor, String mapId, double radius) { mapOperations.createMapEditor(editor, mapId, radius); }
    public void importMapEditor(ServerPlayer editor, String mapId, String directory, double radius) { mapOperations.importMapEditor(editor, mapId, directory, radius); }
    public void cloneMapEditor(ServerPlayer editor, String mapId, String dimension, double radius) { mapOperations.cloneMapEditor(editor, mapId, dimension, radius); }
    public void forkMap(ServerPlayer editor, String sourceId, String targetId) { mapOperations.forkMap(editor, sourceId, targetId); }
    public java.util.concurrent.CompletableFuture<Void> saveMapEditor(ServerPlayer editor) { return mapOperations.saveMapEditor(editor); }
    public java.util.concurrent.CompletableFuture<Void> saveAndExitMapEditor(ServerPlayer editor) { return mapOperations.saveAndExitMapEditor(editor); }

    public void cancelMapEditor(ServerPlayer editor) { mapOperations.cancelMapEditor(editor); }
    public java.util.concurrent.CompletableFuture<Void> saveMapDraft(ServerPlayer editor) { return mapOperations.saveMapDraft(editor); }
    public java.util.concurrent.CompletableFuture<Void> saveDraftAndExitMapEditor(ServerPlayer editor) { return mapOperations.saveDraftAndExitMapEditor(editor); }
    public void exitMapEditor(ServerPlayer editor) { mapOperations.exitMapEditor(editor); }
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
                    throw VeiledOperationException.translated("error.veiled.game.night_not_awaiting_prompt");
                }
                int forced = active.prompts().forceResolveAccordingToPolicy();
                if (forced == 0) throw VeiledOperationException.translated("error.veiled.game.prompt_recovery_requires_choice");
                active.audit("admin_force_night_prompts", Integer.toString(forced));
            }
            default -> throw VeiledOperationException.translated("error.veiled.game.not_waiting_for_night_input");
        }
        active.views().publishAll();
    }

    public void forceNightPlayer(UUID playerId) {
        GameSession active = requireSession();
        if (active.phase() != net.methanium.veiled.game.MatchPhase.NIGHT_SELECTION)
            throw VeiledOperationException.translated("error.veiled.game.not_waiting_for_night_input");
        int forced = active.actions().forceResolveNightDecisions(playerId);
        forced += active.collectiveNightActions().forceResolveUnresolved(playerId);
        active.audit("admin_force_night_player", playerId + ":decisions=" + forced);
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
        ServerPlayer player = server.getPlayerList().getPlayer(playerId);
        if (player != null) voice.synchronize(player);
        if (player != null) sendLifecycle(player);
        if (player != null && observers.observing(playerId)) {
            observerCoordinator.resynchronize(player);
            return;
        }
        if (session() != null) {
            session().views().resynchronize(playerId);
            if (session().host() instanceof net.methanium.veiled.server.match.MinecraftMatchHost host)
                host.resynchronizeCartography(playerId);
        }
    }

    public void publishLifecycle(net.methanium.veiled.network.payload.match.MatchClientLifecycle lifecycle, UUID matchId) {
        if (publishedLifecycle == lifecycle && java.util.Objects.equals(lifecycleMatchId, matchId)) return;
        publishedLifecycle = lifecycle;
        lifecycleMatchId = matchId;
        lifecycleRevision++;
        var payload = new net.methanium.veiled.network.payload.match.MatchLifecyclePayload(
            matchId, lifecycleRevision, lifecycle);
        server.getPlayerList().getPlayers().forEach(player ->
            net.fabricmc.fabric.api.networking.v1.ServerPlayNetworking.send(player, payload));
    }

    private void sendLifecycle(ServerPlayer player) {
        net.fabricmc.fabric.api.networking.v1.ServerPlayNetworking.send(player,
            new net.methanium.veiled.network.payload.match.MatchLifecyclePayload(
                lifecycleMatchId, lifecycleRevision, publishedLifecycle));
    }

    UUID lifecycleMatchId() { return lifecycleMatchId; }

    public void finishSession(GameSession finished) { shutdown.finishSession(finished); }

    public GameStartCheck checkStart() { return startup.checkStart(); }

    public List<String> startErrors() { return startup.startErrors(); }

    void requireWaiting() {
        if (isWaitingOperational()) return;
        if (session() != null) throw new GameRuleException("WAITING_STATE_REQUIRED");
        if (startup.pendingMatchStart != null) throw VeiledOperationException.translated("error.veiled.map.match_map_still_loading");
        throw VeiledOperationException.translated("error.veiled.match.cleanup_pending",
            shutdown.failedStartCleanupStatus().orElseThrow().runtimeId());
    }

    public java.util.Optional<FailedStartCleanupStatus> failedStartCleanupStatus() { return shutdown.failedStartCleanupStatus(); }

    public List<AncillaryCleanupStatus> ancillaryCleanupStatuses() { return shutdown.ancillaryCleanupStatuses(); }

    public boolean hasPendingCleanup() { return shutdown.hasPendingCleanup(); }

    public int retryCleanupNow() { return shutdown.retryCleanupNow(); }

    public boolean stopGame() { return shutdown.stopGame(); }

    public boolean terminateFailedResolution() {
        GameSession active = session();
        if (active == null || active.resolution().status()
                != net.methanium.veiled.game.resolution.ResolutionStatus.FAILED) return false;
        active.audit("admin_terminate_failed_resolution", active.resolution().failure());
        return shutdown.stopGame();
    }

    void runNextTickTasks() { nextTick.runScheduled(server); }

    int queuedNextTickTasks() { return nextTick.size(); }

    public void shutdown() {
        tutorials.shutdown();
        publicLobby.beginShutdown();
        RuntimeException failure = null;
        try {
            try { shutdown.shutdown(); } catch (RuntimeException failed) { failure = shutdown.appendFailure(failure, failed); }
            for (var player : java.util.List.copyOf(server.getPlayerList().getPlayers())) {
                if (net.methanium.veiled.world.RuntimeDimensionIds.isRuntime((net.minecraft.server.level.ServerLevel) player.level())) {
                    try {
                        enterLobby(player);
                        ((net.methanium.veiled.mixin.PlayerListDataAccess) server.getPlayerList()).veiled$playerDataStorage().save(player);
                    } catch (RuntimeException failed) { failure = shutdown.appendFailure(failure, failed); }
                }
            }
            try { publicLobby.finishShutdown(); } catch (RuntimeException failed) { failure = shutdown.appendFailure(failure, failed); }
            if (failure != null) throw failure;
        } finally {
            locatorPolicy.restore();
            voice.shutdown();
            worldHost.shutdown();
            net.methanium.veiled.server.spatial.VoiceRoutingRegistry.closeServer(server);
            int discarded = nextTick.clear(server);
            if (discarded != 0) {
                net.methanium.veiled.Veiled.LOGGER.warn(
                    "Discarded {} Veiled next-tick task(s) during server shutdown", discarded);
            }
        }
    }

    public net.minecraft.resources.ResourceKey<net.minecraft.world.level.Level> lobbyDimension() {
        return publicLobby.currentDestination().level().dimension();
    }

    public boolean hasMapPreview(UUID playerId) { return previews.hasMapPreview(playerId); }

    public void exitMapPreview(UUID playerId) { previews.exitMapPreview(playerId); }

    public void queuePlayerInitialization(ServerPlayer player) { connections.queuePlayerInitialization(player); }

    public void onDisconnectEvent(ServerPlayer player) {
        scenes.disconnect(player);
        tutorials.suspend(player.getUUID());
        net.methanium.veiled.server.spatial.VoiceRoutingRegistry.forServer(server).disconnect(player);
        spatialContexts.disconnect(player);
        publicLobby.readyLobby().ifPresent(runtime -> runtime.forget(player));
        lobbySetupAccess.remove(player.getUUID());
        itemThrows.discard(player.getUUID());
        observerCoordinator.disconnected(player);
        connections.onDisconnectEvent(player);
    }

}
