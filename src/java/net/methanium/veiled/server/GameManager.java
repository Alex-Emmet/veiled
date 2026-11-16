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
    final WaitingRoomCoordinator roomPresence = new WaitingRoomCoordinator(this);
    final WaitingVoiceService waitingVoice = new WaitingVoiceService(this);
    private final PublishedCartographyService publishedCartography = new PublishedCartographyService(this);
    net.methanium.veiled.hosting.catalogue.InstalledMapSelection hostedSelection() { return hostedMaps.snapshot().selection(); }
    public void requestPublishedCartography(ServerPlayer player, net.methanium.veiled.network.payload.cartography.PublishedCartographyProtocol.Request request) { publishedCartography.request(player, request); }
    public void cancelPublishedCartography(ServerPlayer player, net.methanium.veiled.network.payload.cartography.PublishedCartographyProtocol.Cancel request) {
        if (roomEpoch().equals(request.epoch())) publishedCartography.cancel(player.getUUID(), request.requestId());
    }
    public void bindWaitingVoice(de.maxhenkel.voicechat.api.VoicechatServerApi api) { if (api != null) waitingVoice.bind(api); }
    private final SetupApplicationService setupApplications = new SetupApplicationService(this);
    public net.methanium.veiled.network.payload.setup.SetupApplyResultPayload requestStart(ServerPlayer actor,
            net.methanium.veiled.network.payload.match.StartMatchPayload request) { return setupApplications.start(actor, request); }
    public net.methanium.veiled.network.payload.setup.SetupPreviewProtocol.Result previewSetup(ServerPlayer actor,
            net.methanium.veiled.network.payload.setup.SetupPreviewProtocol.Request request) { return setupApplications.preview(actor, request); }
    public java.util.concurrent.CompletableFuture<net.methanium.veiled.network.payload.setup.SetupApplyResultPayload> applySetup(ServerPlayer actor,
            net.methanium.veiled.network.payload.setup.ApplySetupPayload command) {
        return setupApplications.apply(actor, command);
    }
    final PlayerConnectionCoordinator connections = new PlayerConnectionCoordinator(this);
    final MapPreviewCoordinator previews = new MapPreviewCoordinator(this);
    final MapOperationsCoordinator mapOperations = new MapOperationsCoordinator(this);
    final MinecraftServer server;
    private final net.methanium.veiled.server.recap.ServerRecapDelivery recaps;
    public net.methanium.veiled.server.recap.ServerRecapDelivery recaps() { return recaps; }
    private final ServerDiagnostics diagnostics;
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
    final ConfigStore configStore;
    private final net.methanium.veiled.server.hosting.HostedServerContext hostedContext;
    final HostedMapService hostedMaps;
    private final net.methanium.veiled.map.PanoramaStore panoramas;
    private final PanoramaService panoramaService;
    private final AssetSendScheduler assetSendScheduler;
    public AssetSendScheduler assetSendScheduler() { return assetSendScheduler; }
    public PanoramaService panoramaService() { return panoramaService; }
    private final java.nio.file.Path sourceMaps;
    private final java.nio.file.Path sourceWorlds;
    private final net.methanium.veiled.world.WorldIoExecutor packageExports = new net.methanium.veiled.world.WorldIoExecutor("Veiled-Package-Export", 1);
    private boolean exportInProgress;
    private volatile boolean stopping;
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
    public void enterLobby(ServerPlayer player) {
        if (installedSources()) connections.prepareWaitingPlayer(player); else scenes.enterLobby(player);
    }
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
    final net.methanium.veiled.config.MatchPresetRepository matchPresets;

    public record FailedStartCleanupStatus(MatchId matchId, String runtimeId, int failures,
            long queuedTicks, long nextRetryTicks, String lastFailure) {}
    public record AncillaryCleanupStatus(MatchId matchId, int failures, long queuedTicks,
            long nextRetryTicks, List<String> pendingSteps, String lastFailure) {}

    private static final int INVENTORY_SWEEP_INTERVAL = 20;
    private static final long ACCESS_REFRESH_TICKS = 100L;
    private static final long ACCESS_RETRY_TICKS = 20L;
    record ClientAccess(boolean setupAllowed, boolean inventoryRestricted) {}
    private record ClientAccessDelivery(ClientAccess state, long sentTick) {}
    private final Map<UUID, ClientAccessDelivery> lobbySetupAccess = new java.util.HashMap<>();
    private final Map<UUID, Long> lobbyAccessRetryAfter = new java.util.HashMap<>();
    private String operationalSubsystem = "idle";
    private final Map<String, Integer> operationalFailures = new java.util.LinkedHashMap<>();
    private String lastOperationalFailure;
    private UUID faultedMatchId;
    private net.methanium.veiled.server.match.PausedParticipantGuard pauseGuard;
    private String faultedMatchReason;
    private final CommandVisibilitySynchronizer commandVisibility = new CommandVisibilitySynchronizer();
    private int startCheckTick = Integer.MIN_VALUE;
    private long lifecycleRevision;
    private long lastLifecycleBroadcastTick = Long.MIN_VALUE;
    private static final long LIFECYCLE_REFRESH_TICKS = 100L;
    MatchPacketSender packetSender = net.fabricmc.fabric.api.networking.v1.ServerPlayNetworking::send;
    private net.methanium.veiled.network.payload.match.MatchClientLifecycle publishedLifecycle =
        net.methanium.veiled.network.payload.match.MatchClientLifecycle.WAITING;
    private UUID lifecycleMatchId;
    private boolean startReady;
    final net.methanium.veiled.server.admin.NextMatchRoleAssignments nextMatchRoles =
        new net.methanium.veiled.server.admin.NextMatchRoleAssignments();
    private record PinValidationInputs(net.methanium.veiled.game.role.RosterConfiguration configuration,
        List<UUID> participants, long revision) {}
    private PinValidationInputs pinValidationInputs;
    private List<net.methanium.veiled.map.validation.ValidationIssue> pinValidationIssues = List.of();
    private record StartCheckInputs(WaitingConfig config, WaitingRoster.Snapshot roster, MapDefinition map,
        long roleAssignmentRevision) {}
    private StartCheckInputs startCheckInputs;
    private final MapSaveRecovery recovery;
    final net.methanium.veiled.map.MapDeletionTransactionStore deletionTransactions;
    final MapSaveTransactionStore mapSaveTransactions;

    public GameManager(MinecraftServer server) {
        this(server, null);
    }

    public boolean installedSources() { return hostedContext != null; }
    public void selectHostedMap(ServerPlayer actor, net.methanium.veiled.network.payload.setup.SelectHostedMapPayload command) {
        if (hostedMaps != null) hostedMaps.select(actor, command);
    }
    public void cancelHostedMap(ServerPlayer actor,net.methanium.veiled.network.payload.setup.HostedMapProgressPayload.Cancel command){if(hostedMaps!=null)hostedMaps.cancel(actor,command);}
    net.methanium.veiled.world.ResolvedMatchSource retainMatchSource() {
        return hostedContext == null ? null : new net.methanium.veiled.world.ResolvedMatchSource(hostedMaps.source().retain());
    }
    public boolean privateWaitingRestricted(ServerPlayer player) {
        return installedSources() && !roomPresence.active(player.getUUID());
    }
    String hostedMapId() { return hostedSelection() == null ? null : hostedSelection().mapId(); }
    MapDefinition matchMap(String id) {
        if (!installedSources()) return maps.get(id);
        var source = hostedMaps.source();
        return source != null && source.definition().id().equals(id) ? source.definition() : null;
    }
    MapDefinition requireMatchMap(String id) {
        var map = matchMap(id);
        if (map == null) throw VeiledOperationException.translated("error.veiled.map.unknown_id", id);
        return map;
    }
    java.util.Collection<MapDefinition> matchMaps() {
        if (!installedSources()) return maps.all();
        return hostedMaps.source() == null ? List.of() : List.of(hostedMaps.source().definition());
    }
    UUID hostedOwner() { return hostedContext.owner(); }
    boolean stopping() { return stopping; }
    public UUID roomEpoch() { return roomPresence.epoch(); }
    public void setRoomReady(ServerPlayer actor, net.methanium.veiled.network.payload.setup.SetRoomReadyPayload request) {
        var result=roomPresence.setReady(actor,request);
        roomPresence.publish(actor);
        packetSender.send(actor,result);
    }
    public void requestPublicReferences(ServerPlayer player, UUID epoch) { configuration.requestReferences(player, epoch); }
    void setupDisconnected(UUID player) { setupApplications.disconnected(player); configuration.disconnected(player); }
    UUID lastReferenceMatchId() { return configuration.lastReferenceMatchId(); }

    void requireEditableSources() {
        if (installedSources()) throw new IllegalStateException("Installed packages cannot be edited or deleted");
        if (exportInProgress) throw new IllegalStateException("Map publication is leased for export");
    }

    public java.util.concurrent.CompletableFuture<java.nio.file.Path> exportMapPackage(String id) {
        requireEditableSources();
        if (server.getPackRepository().getSelectedIds().stream().anyMatch(pack -> pack.startsWith("file/"))) {
            throw new IllegalStateException("Publish with the managed host's built-in datapacks, not world-local datapacks");
        }
        if (stopping || !mapOperations.canReloadMaps()) throw new IllegalStateException("Close map editors and previews before exporting");
        MapDefinition definition = maps.require(id);
        exportInProgress = true;
        var configPath = net.fabricmc.loader.api.FabricLoader.getInstance().getConfigDir().resolve("veiled/package-export.properties");
        String minecraftVersion = net.minecraft.SharedConstants.getCurrentVersion().name();
        return packageExports.supply(() -> net.methanium.veiled.map.packageio.MapPackageExporter.export(definition,
            sourceMaps, sourceWorlds, panoramas, mapSaveTransactions,
            net.methanium.veiled.map.packageio.PackageExportConfiguration.load(configPath), minecraftVersion,
            () -> stopping || Thread.currentThread().isInterrupted())).whenComplete((result, failure) -> server.execute(() -> exportInProgress = false));
    }

    public GameManager(MinecraftServer server, net.methanium.veiled.server.hosting.HostedServerContext context) {
        this.server = server;
        recaps = new net.methanium.veiled.server.recap.ServerRecapDelivery(this, server);
        diagnostics = ServerRuntime.diagnostics(server);
        hostedContext = context;
        configStore = context == null ? ConfigStore.defaultStore() : new ConfigStore(context.storage().profileRoot().resolve("waiting.json"));
        waitingRosterStore = context == null ? WaitingRosterStore.defaultStore()
            : new WaitingRosterStore(context.storage().profileRoot().resolve("roster.json"));
        waitingRoster = waitingRosterStore.load();
        MinecraftPresentation.clearStaleMatchTeam(server);
        boolean hasPersistedWaitingConfig = configStore.waitingExists();
        WaitingConfig loadedWaiting = configStore.loadWaiting();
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
        matchPresets = new net.methanium.veiled.config.MatchPresetRepository(configDir.resolve("veiled/match-presets.json"));
        String configuredStorage = System.getProperty("veiled.storageRoot");
        java.nio.file.Path storageRoot = configuredStorage == null || configuredStorage.isBlank()
            ? null : java.nio.file.Path.of(configuredStorage).toAbsolutePath().normalize();
        java.nio.file.Path mapsDir = storageRoot == null
            ? configDir.resolve("veiled").resolve("maps") : storageRoot.resolve("maps");
        java.nio.file.Path transactionsDir = storageRoot == null
            ? configDir.resolve("veiled").resolve("map-transactions") : storageRoot.resolve("map-transactions");
        java.nio.file.Path worldRoot = storageRoot == null ? gameDir.resolve("veiled-worlds") : storageRoot.resolve("worlds");
        panoramas = new net.methanium.veiled.map.PanoramaStore((storageRoot == null ? gameDir : storageRoot).resolve("media/panoramas"));
        if (context != null) {
            mapsDir = context.source().root().resolve("payload/maps");
            worldRoot = context.source().root().resolve("payload/worlds");
            transactionsDir = context.storage().transactions();
        }
        sourceMaps = mapsDir;
        sourceWorlds = worldRoot;
        net.methanium.veiled.Veiled.LOGGER.info("Veiled game directory: {}", gameDir);
        if (storageRoot != null) net.methanium.veiled.Veiled.LOGGER.info("Veiled persistent storage override: {}", storageRoot);
        net.methanium.veiled.Veiled.LOGGER.info("Veiled map metadata: {}", mapsDir);
        net.methanium.veiled.Veiled.LOGGER.info("Veiled world templates: {}", worldRoot.resolve("templates"));
        net.methanium.veiled.Veiled.LOGGER.info("Veiled transaction directory: {}", transactionsDir);
        maps = new MapRepository(context == null ? new MapStore(mapsDir, validation) : MapStore.readOnly(mapsDir, validation), validation);
        hostedMaps = context == null ? null : new HostedMapService(this, context, loadedWaiting);
        if (hostedMaps != null) loadedWaiting = hostedMaps.snapshot().config();
        if (hasPersistedWaitingConfig) configuration.validatePersistedWaitingConfiguration(loadedWaiting);
        configuration.waitingConfig = loadedWaiting;
        if (hostedMaps != null) configuration.restoreHostedRevision(hostedMaps.snapshot().configRevision());
        worldConfigPath = context == null ? configDir.resolve("veiled/world.properties") : context.storage().profileRoot().resolve("world.properties");
        var worldConfig = WorldConfigStore.load(worldConfigPath, server.overworld());
        templateStore = context == null ? new WorldTemplateStore(worldRoot.resolve("templates"))
            : WorldTemplateStore.readOnly(worldRoot.resolve("templates"));
        acousticArtifacts = context == null ? new net.methanium.veiled.acoustic.AcousticArtifactStore(worldRoot.resolve("acoustics"))
            : net.methanium.veiled.acoustic.AcousticArtifactStore.readOnly(worldRoot.resolve("acoustics"));
        mapSaveTransactions = new MapSaveTransactionStore(transactionsDir);
        deletionTransactions = new net.methanium.veiled.map.MapDeletionTransactionStore(transactionsDir.resolve("deletions"));
        net.methanium.veiled.Veiled.LOGGER.info(
            "Map discovery: published={}, drafts={}, legacy={}, problems={}",
            maps.all().size(), maps.validDraftCount(), maps.legacyMaps().size(), maps.loadProblems().size());
        var levelLifecycle = new net.methanium.veiled.world.MinecraftServerLevelLifecycle(server);
        worldHost = new MinecraftWorldHost(server,
            new MinecraftDynamicDimensionBackend(server, levelLifecycle,
                templateStore,
                context == null ? worldRoot.resolve("runtime") : context.storage().runtimeWorlds()), worldConfig, acousticArtifacts);
        worldHost.recoveryLocation();
        lobbyReleases = new net.methanium.veiled.server.lobby.LobbyReleaseStore(worldRoot.resolveSibling("lobby-releases"),
            worldRoot, templateStore, acousticArtifacts, worldHost.artifactPins());
        recovery = new MapSaveRecovery(maps, templateStore, acousticArtifacts, mapSaveTransactions, worldHost.artifactPins());
        if (context == null) recovery.recover();
        publicLobby = new net.methanium.veiled.server.lobby.PublicLobbyCoordinator(server, worldHost, lobbyReleases,
            context == null ? net.methanium.veiled.server.lobby.PublicLobbyConfig.load(worldConfigPath)
                : new net.methanium.veiled.server.lobby.PublicLobbyConfig(false, ""));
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
        if (context == null) recoverMapDeletions(mapSaveTransactions);
        var playerStorage = ((net.methanium.veiled.mixin.PlayerListDataAccess) server.getPlayerList())
            .veiled$playerDataStorage();
        java.nio.file.Path playerDirectory = ((net.methanium.veiled.mixin.PlayerDataStorageAccess)
            playerStorage).veiled$playerDirectory().toPath();
        int repaired = PlayerDataSafety.repairDirectory(playerDirectory, PlayerPersistenceAnchor.from(worldHost.waitingAnchor()));
        if (repaired > 0) {
            net.methanium.veiled.Veiled.LOGGER.warn(
                "Repaired {} player data file(s) that referenced disposable Veiled runtime dimensions", repaired);
        }
        voice = new VoicePolicyService(server, observers);
        sessions = new GameSessionFactory(server, hands, worldHost, context == null ? MatchAuditStore.defaultStore()
            : new MatchAuditStore(context.storage().auditLogs()), voice, content, rosterAnalysis);
        editorRuntimes = new EditorRuntimeRegistry();
        var editorPublisher = new net.methanium.veiled.network.MapEditorViewPublisher(server, editorRuntimes);
        var mapEditor = new MapEditorService(maps, editorRuntimes, editorPublisher);
        mapAdmin = new MapAdministrationService(mapEditor,
            () -> context == null && !exportInProgress && isWaitingOperational());
        editorWorlds = new MapEditorWorldController(server, nextTick, mapAdmin, maps, worldHost,
             new MapRevisionCommitter(worldHost, acousticArtifacts, mapSaveTransactions, server,
                recovery::recover,
                definition -> definition.equals(maps.getEditable(definition.id()))), editorRuntimes, panoramas);
        assetSendScheduler = new AssetSendScheduler(server);
        panoramaService = new PanoramaService(this,mapEditor,panoramas,
            (context == null ? (storageRoot == null ? gameDir : storageRoot) : context.storage().profileRoot())
                .resolve("media/panorama-uploads"));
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
        try {
            tickOperational(tick);
        } catch (RuntimeException failure) {
            operationalFailures.merge(operationalSubsystem, 1, Integer::sum);
            lastOperationalFailure = MatchShutdownCoordinator.summarizeFailure(failure);
            net.methanium.veiled.Veiled.LOGGER.error("Veiled operational tick failed in {} at tick {}",
                operationalSubsystem, tick, failure);
        } finally {
            runRecoveryStep("waiting-persistence", configuration::tickPersistence);
            if (hostedMaps != null) runRecoveryStep("hosted-persistence", hostedMaps::tickPersistence);
            runRecoveryStep("photograph-completions", () -> {
                var active = session();
                if (active != null && active.photography().repository()
                        instanceof net.methanium.veiled.server.photography.PhotoStorageLease lease) {
                    active.photography().takeDiscardedPhotos().forEach(lease::discard);
                    lease.drain();
                }
            });
            runRecoveryStep("match-recap", recaps::tick);
            runRecoveryStep("match-termination", () -> shutdown.tickTermination(tick));
            runRecoveryStep("failed-start-cleanup", () -> shutdown.retryFailedStartCleanup(tick));
            runRecoveryStep("detached-cleanup", () -> shutdown.retryDetachedCleanups(tick));
            runRecoveryStep("client-state-reconciliation", () -> reconcileClientState(tick));
            runRecoveryStep("optional-panorama", panoramaService::tick);
            runRecoveryStep("optional-asset-delivery", assetSendScheduler::tick);
            if(hostedMaps!=null)runRecoveryStep("map-selection-progress",hostedMaps::publishProgress);
        }
    }

    private void runRecoveryStep(String operation, Runnable action) {
        var stage = ServerDiagnostics.stage(operation);
        try (var scope = diagnostics == null ? null : diagnostics.enter(stage)) {
            action.run();
        } catch (RuntimeException failure) {
            if (diagnostics != null) diagnostics.failure(stage, failure);
            net.methanium.veiled.Veiled.LOGGER.error("Veiled recovery step '{}' failed", operation, failure);
        }
    }

    private void reconcileClientState(long tick) {
        var active = session();
        var lifecycle = active == null
            ? shutdown.pendingFailedStartCleanup != null
                ? net.methanium.veiled.network.payload.match.MatchClientLifecycle.RETURNING_TO_LOBBY
                : net.methanium.veiled.network.payload.match.MatchClientLifecycle.WAITING
            : active.finished() || shutdown.terminationRequested(active)
                ? net.methanium.veiled.network.payload.match.MatchClientLifecycle.RETURNING_TO_LOBBY
                : active.phase() == net.methanium.veiled.game.MatchPhase.GAME_END
                    ? net.methanium.veiled.network.payload.match.MatchClientLifecycle.GAME_END
                    : net.methanium.veiled.network.payload.match.MatchClientLifecycle.ACTIVE;
        publishLifecycle(lifecycle, active == null ? lifecycleMatchId : active.matchId().value());
        if (active != null) {
            if (configuration.bookReferencePublicationDue(tick)) {
                runRecoveryStep("active-book-reference", configuration::publishBookReference);
            }
        } else {
            configuration.publishPendingConfiguration(tick);
        }
    }

    private void tickOperational(long tick) {
        tickSubsystem(net.methanium.veiled.debug.performance.PerformanceStage.SERVER_WAITING_CONFINEMENT, roomPresence::enforceWaiting);
        tickSubsystem(net.methanium.veiled.debug.performance.PerformanceStage.SERVER_WAITING_VOICE, waitingVoice::refresh);
        tickSubsystem(net.methanium.veiled.debug.performance.PerformanceStage.SERVER_ITEM_THROWS, () -> itemThrows.cleanup(session(), tick));
        tickSubsystem(net.methanium.veiled.debug.performance.PerformanceStage.SERVER_LOBBY_CARTOGRAPHY, lobbyCartography::tick);
        tickSubsystem(net.methanium.veiled.debug.performance.PerformanceStage.SERVER_WORLD_HOST, worldHost::tick);
        tickSubsystem(net.methanium.veiled.debug.performance.PerformanceStage.SERVER_PUBLIC_LOBBY, publicLobby::tick);
        tickSubsystem(net.methanium.veiled.debug.performance.PerformanceStage.SERVER_TUTORIALS, () -> publicLobby.readyLobby().ifPresent(tutorials::tick));
        tickSubsystem(net.methanium.veiled.debug.performance.PerformanceStage.SERVER_SCENE_TRANSITIONS, scenes::tick);
        tickSubsystem(net.methanium.veiled.debug.performance.PerformanceStage.SERVER_MAP_SERVICES, () -> tickMapServices(tick));
        tickSubsystem(net.methanium.veiled.debug.performance.PerformanceStage.SERVER_MATCH_STARTUP, () -> startup.finishPendingMatchStart(tick));
        tickSubsystem(net.methanium.veiled.debug.performance.PerformanceStage.SERVER_PREVIEWS, this::tickPreviewServices);
        tickSubsystem(net.methanium.veiled.debug.performance.PerformanceStage.SERVER_CONNECTIONS, () -> connections.processPendingConnections(tick));
        tickSubsystem(net.methanium.veiled.debug.performance.PerformanceStage.SERVER_OBSERVER_COORDINATION, observerCoordinator::tick);
        tickSubsystem(net.methanium.veiled.debug.performance.PerformanceStage.SERVER_LOBBY_ACCESS_PUBLICATION, this::publishChangedLobbySetupAccess);
        tickSubsystem(net.methanium.veiled.debug.performance.PerformanceStage.SERVER_PUBLISHED_CARTOGRAPHY, publishedCartography::tick);
        if (tick % INVENTORY_SWEEP_INTERVAL == 0)
            tickSubsystem(net.methanium.veiled.debug.performance.PerformanceStage.SERVER_INVENTORY_ENFORCEMENT, connections::enforceInventories);
        GameSession active = session();
        if (active == null) {
            if (pauseGuard != null) pauseGuard.clear();
            tickSubsystem(net.methanium.veiled.debug.performance.PerformanceStage.SERVER_WAITING_CONFIGURATION, () -> tickWaitingServices(tick));
            return;
        }
        tickActiveMatch(active, tick);
        if (pauseGuard != null) {
            if (active.paused()) tickSubsystem(net.methanium.veiled.debug.performance.PerformanceStage.SERVER_PAUSE_MOVEMENT, () -> pauseGuard.enforce(active));
            else pauseGuard.clear();
        }
        if (tick % 20 == 0) tickSubsystem(net.methanium.veiled.debug.performance.PerformanceStage.SERVER_MATCH_PUBLICATION_RETRY, () -> active.views().retryPendingPublications());
        if (active.finished() || shutdown.terminationRequested(active) || session() != active) return;
        tickSubsystem(net.methanium.veiled.debug.performance.PerformanceStage.SERVER_PORTALS, () -> tickPortalServices(active));
        if (!active.paused()) tickSubsystem(net.methanium.veiled.debug.performance.PerformanceStage.SERVER_MAP_BOUNDARY, () -> MapBoundaryController.enforce(server, active,
            startup.activeMatch.runtimeMap()));
        tickSubsystem(net.methanium.veiled.debug.performance.PerformanceStage.SERVER_ACOUSTICS, () -> tickAcousticsFor(active));
        tickSubsystem(net.methanium.veiled.debug.performance.PerformanceStage.SERVER_COMMAND_VISIBILITY, () -> commandVisibility.synchronize(server));
    }

    private boolean tickSubsystem(net.methanium.veiled.debug.performance.PerformanceStage stage, Runnable operation) {
        String subsystem = stage.name();
        try (var scope = diagnostics == null ? null : diagnostics.enter(stage)) {
            operation.run();
            return true;
        } catch (RuntimeException failure) {
            if (diagnostics != null) diagnostics.failure(stage, failure);
            int failures = operationalFailures.merge(subsystem, 1, Integer::sum);
            lastOperationalFailure = MatchShutdownCoordinator.summarizeFailure(failure);
            if (failures == 1 || failures % 100 == 0) {
                net.methanium.veiled.Veiled.LOGGER.error("Veiled subsystem '{}' failed at tick {} (failure {})",
                    subsystem, server.getTickCount(), failures, failure);
            }
            return false;
        }
    }

    private void tickActiveMatch(GameSession active, long tick) {
        if (active.finished() || shutdown.terminationRequested(active)
                || active.matchId().value().equals(faultedMatchId)) return;
        var owned = startup.activeMatch;
        if (owned == null || owned.session() != active) {
            net.methanium.veiled.Veiled.LOGGER.error("Refusing to tick match without its runtime: {}", active.matchId());
            return;
        }
        try (var scope = diagnostics == null ? null : diagnostics.enter(net.methanium.veiled.debug.performance.PerformanceStage.SERVER_ACTIVE_MATCH)) {
            active.tick(tick);
        } catch (RuntimeException failure) {
            if (diagnostics != null) diagnostics.failure(net.methanium.veiled.debug.performance.PerformanceStage.SERVER_ACTIVE_MATCH, failure);
            faultedMatchId = active.matchId().value();
            faultedMatchReason = MatchShutdownCoordinator.summarizeFailure(failure);
            net.methanium.veiled.Veiled.LOGGER.error("Match {} entered a faulted state during authoritative rule progression",
                active.matchId(), failure);
        }
    }

    private void tickMapServices(long tick) {
        mapAdmin.tickWorldBrush();
        editorWorlds.tick();
        if (tick % 40 == 0) mapAdmin.refreshWorldValidation();
    }

    private void tickPreviewServices() {
        previews.finishPendingPreviews();
        connections.processPendingHandCleanup();
        previews.releaseEmptyDeferredPreviews();
        editorWorlds.releaseEmptyDeferredCleanup();
    }

    private void tickWaitingServices(long tick) {
        if (tick % 200 == 0) verifyWaitingOwnership("waiting");
        configuration.flushRoleSetupChanges();
        tickSubsystem(net.methanium.veiled.debug.performance.PerformanceStage.SERVER_WAITING_COMMAND_VISIBILITY, () -> commandVisibility.synchronize(server));
    }

    private void tickPortalServices(GameSession active) {
        if (startup.activeMatch.portalStates() != null) {
            startup.activeMatch.portalStates().synchronize(active.phase());
            startup.activeMatch.portalStates().reconcilePhysicalStates();
        }
        if (startup.activeMatch.portalAccess() != null)
            startup.activeMatch.portalAccess().synchronize(startup.activeMatch.portalStates(), active.phase());
    }

    private void tickAcousticsFor(GameSession active) {
        AcousticMode acousticMode = switch (active.phase()) {
            case NIGHT_SELECTION, NIGHT_RESOLUTION -> AcousticMode.NIGHT;
            default -> AcousticMode.DAY;
        };
        tickAcoustics(acousticMode);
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
    public void startGame(UUID initiatedBy, long expectedSetupRevision) {
        requireWaiting();
        long actual = configuration.setupSnapshot(net.methanium.veiled.network.payload.setup.SetupSnapshotPayload.PUSH).revision();
        if (actual != expectedSetupRevision) throw new GameRuleException("CONFIGURATION_STALE");
        startup.startGame(initiatedBy);
    }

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
        if (active == null || active.runtime().world().level() != level || active.portalAccess() == null)
            return net.methanium.veiled.acoustic.access.PortalInteractionDecision.UNRESTRICTED;
        if (!playerInputsAllowed(active.session()))
            return net.methanium.veiled.acoustic.access.PortalInteractionDecision.ACCESS_DENIED;
        if (active.portalStates() != null && active.portalStates().isNightLocked(pos))
            return net.methanium.veiled.acoustic.access.PortalInteractionDecision.NIGHT_LOCKED;
        if (active.session().phase() != net.methanium.veiled.game.MatchPhase.FREE_DAY
                && active.session().phase() != net.methanium.veiled.game.MatchPhase.RETURN_HOME)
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
        if (active == null || !playerInputsAllowed(active.session()) || active.portalAccess() == null
                || active.runtime().world().level() != player.level()
                || !player.isWithinBlockInteractionRange(pos, 0.0)) return false;
        return active.portalAccess().knock(player, pos);
    }

    public net.minecraft.world.InteractionResult operateMatchPortal(ServerPlayer player,
            net.minecraft.server.level.ServerLevel level, net.minecraft.world.phys.BlockHitResult hit) {
        var active = startup.activeMatch;
        if (active == null || !playerInputsAllowed(active.session()) || active.runtimeMap().level() != level
                || active.portalStates() == null || active.portalAccess() == null)
            return net.minecraft.world.InteractionResult.PASS;
        return active.portalStates().operate(player, hit, active.portalAccess());
    }

    public net.minecraft.world.InteractionResult useMatchDoorTool(ServerPlayer player,
            net.minecraft.server.level.ServerLevel level, net.minecraft.world.InteractionHand hand,
            net.minecraft.world.phys.BlockHitResult hit) {
        var active = startup.activeMatch;
        if (active != null && active.runtimeMap().level() == level && !playerInputsAllowed(active.session()))
            return net.minecraft.world.InteractionResult.FAIL;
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
        lines.add("operational tick failures=" + operationalFailures + ", last failure=" + lastOperationalFailure);
        if (faultedMatchId != null) lines.add("faulted match=" + faultedMatchId + ", reason=" + faultedMatchReason);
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
    public void applyMatchPreset(String id) { configuration.applyMatchPreset(matchPresets.require(id)); }

    public void setRosterCounts(RosterCounts counts) { configuration.setRosterCounts(counts); }

    public void applyRolePoolOperation(RolePoolOperation operation) { configuration.applyRolePoolOperation(operation); }

    public net.methanium.veiled.network.view.RosterSetupView rosterSetupView() { return configuration.rosterSetupView(); }

    public java.util.Set<String> configuredRoleIds() { return configuration.configuredRoleIds(); }

    public void toggleHand(UUID playerId, HandState gesture) {
        if (session() != null) {
            requireSession().requirePlayerInputs();
            if (!healthyMatch(session())) throw new GameRuleException("MATCH_FAULTED");
        }
        connections.toggleHand(playerId, gesture);
    }

    public HandStateService hands() { return hands; }
    public net.methanium.veiled.server.item.MatchThrowService itemThrows() { return itemThrows; }
    public VoicePolicyService voice() { return voice; }
    public GameState state() { return session() == null ? GameState.WAITING : GameState.PLAYING; }
    public GameSession session() { return startup.activeMatch == null ? null : startup.activeMatch.session(); }
    public boolean matchMutationsAllowed(GameSession active) {
        return healthyMatch(active);
    }
    public boolean healthyMatch(GameSession active) {
        return active != null && active == session() && !active.finished() && !shutdown.terminationRequested(active)
            && !active.matchId().value().equals(faultedMatchId)
            && active.resolution().status() != net.methanium.veiled.game.resolution.ResolutionStatus.FAILED;
    }
    public boolean playerInputsAllowed(GameSession active) { return healthyMatch(active) && !active.paused(); }
    public boolean pausedParticipant(UUID id) {
        var active = session();
        return active != null && active.paused() && active.findPlayer(id) != null;
    }
    public void reanchorPausedParticipant(UUID id) { if (pauseGuard != null) pauseGuard.reanchor(id); }
    void releasePause(GameSession active) {
        if (active != session()) return;
        active.leavePauseForGameEnd();
        if (pauseGuard != null) pauseGuard.clear();
    }

    public net.methanium.veiled.game.admin.AdminResult pauseMatch(boolean paused,
            net.methanium.veiled.game.admin.AdminActor actor) {
        usingServerThread();
        var active = requireSession();
        if (!healthyMatch(active)) return net.methanium.veiled.game.admin.AdminResult.rejected(
            net.methanium.veiled.game.admin.AdminResult.Code.FAILED, "match_faulted");
        if (paused == active.paused()) return active.setPaused(paused, server.getTickCount(), actor);
        if (paused && !active.canPause()) return net.methanium.veiled.game.admin.AdminResult.rejected(
            net.methanium.veiled.game.admin.AdminResult.Code.LOCKED, "pause_boundary_required");
        if (pauseGuard == null) pauseGuard = new net.methanium.veiled.server.match.PausedParticipantGuard(server);
        if (paused) pauseGuard.prepareAnchors(active);
        var result = active.setPaused(paused, server.getTickCount(), actor);
        if (paused && result.changed()) {
            pauseGuard.enterPreparedPause();
            for (var participant : active.players()) itemThrows.discard(participant.id());
        } else if (!paused) pauseGuard.clear();
        return result;
    }
    public boolean matchFaulted() {
        var active = session();
        return active != null && (active.matchId().value().equals(faultedMatchId)
            || active.resolution().status() == net.methanium.veiled.game.resolution.ResolutionStatus.FAILED);
    }
    public net.methanium.veiled.game.admin.AdminResult setPlayerRole(UUID player, String roleId,
            net.methanium.veiled.game.admin.TeamPolicy policy, net.methanium.veiled.game.admin.AdminActor actor, String reason) {
        usingServerThread();
        var active = session();
        if (active == null) return net.methanium.veiled.game.admin.AdminResult.rejected(
            net.methanium.veiled.game.admin.AdminResult.Code.UNAVAILABLE, "ACTIVE_MATCH_REQUIRED");
        if (!healthyMatch(active)) return net.methanium.veiled.game.admin.AdminResult.rejected(
            net.methanium.veiled.game.admin.AdminResult.Code.FAILED, "MATCH_UNHEALTHY");
        return active.adminRoles().set(player, roleId, policy, actor, reason);
    }
    public boolean matchTerminating() { return session() != null && shutdown.terminationRequested(session()); }

    public net.methanium.veiled.game.admin.AdminResult chooseAdminDecision(net.methanium.veiled.game.admin.AdminActor actor,
            UUID owner, UUID token, java.util.function.Supplier<AbilityTarget> parser) {
        usingServerThread();
        var active = requireSession();
        if (!healthyMatch(active)) return net.methanium.veiled.game.admin.AdminResult.rejected(
            net.methanium.veiled.game.admin.AdminResult.Code.FAILED, "match_faulted");
        return active.adminDecisions().choose(actor, owner, token, parser);
    }
    public net.methanium.veiled.game.admin.AdminResult recoverAdminDecision(net.methanium.veiled.game.admin.AdminActor actor,
            UUID owner, UUID token) {
        usingServerThread();
        var active = requireSession();
        if (!healthyMatch(active)) return net.methanium.veiled.game.admin.AdminResult.rejected(
            net.methanium.veiled.game.admin.AdminResult.Code.FAILED, "match_faulted");
        return active.adminDecisions().recover(actor, owner, token);
    }
    public List<net.methanium.veiled.debug.AuditEntry> auditEntries() {
        return session() == null ? List.of() : session().auditEntries();
    }
    public WaitingConfig waitingConfig() { return configuration.waitingConfig(); }
    public boolean nextRoleAssignmentsLocked() { return startup.pendingMatchStart != null; }

    public net.methanium.veiled.server.admin.NextMatchRoleAssignments.Snapshot nextRoleAssignmentsSnapshot() {
        return nextMatchRoles.snapshot();
    }

    public net.methanium.veiled.game.admin.AdminResult setNextRoleAssignment(UUID player, String roleId) {
        usingServerThread();
        var code = net.methanium.veiled.game.admin.AdminResult.Code.INVALID;
        if (nextRoleAssignmentsLocked()) return net.methanium.veiled.game.admin.AdminResult.rejected(
            net.methanium.veiled.game.admin.AdminResult.Code.LOCKED, "ALLOCATION_LOCKED");
        if (waitingRoster.find(player).isEmpty() && server.getPlayerList().getPlayer(player) == null
                && (session() == null || session().findPlayer(player) == null))
            return net.methanium.veiled.game.admin.AdminResult.rejected(code, "UNKNOWN_PLAYER");
        if (!content.roles().containsKey(roleId)) return net.methanium.veiled.game.admin.AdminResult.rejected(code, "UNKNOWN_ROLE");
        if (!waitingConfig().roster().configuration().possibleRoleIds().contains(roleId))
            return net.methanium.veiled.game.admin.AdminResult.rejected(code, "RESERVED_ROLE_DISABLED");
        var identity = net.methanium.veiled.game.role.RoleSamplingIdentity.of(roleId);
        if (nextMatchRoles.snapshot().entries().entrySet().stream().anyMatch(entry -> !entry.getKey().equals(player)
                && net.methanium.veiled.game.role.RoleSamplingIdentity.of(entry.getValue().roleId()).equals(identity)))
            return net.methanium.veiled.game.admin.AdminResult.rejected(code, "DUPLICATE_ROLE_IDENTITY");
        if (!nextMatchRoles.set(player, roleId)) return net.methanium.veiled.game.admin.AdminResult.unchanged("RESERVATION_UNCHANGED");
        configuration.invalidateSetupProjection();
        return net.methanium.veiled.game.admin.AdminResult.applied("RESERVATION_SET");
    }

    public net.methanium.veiled.game.admin.AdminResult clearNextRoleAssignment(UUID player) {
        usingServerThread();
        if (nextRoleAssignmentsLocked()) return net.methanium.veiled.game.admin.AdminResult.rejected(
            net.methanium.veiled.game.admin.AdminResult.Code.LOCKED, "ALLOCATION_LOCKED");
        if (!nextMatchRoles.clear(player)) return net.methanium.veiled.game.admin.AdminResult.unchanged("RESERVATION_ABSENT");
        configuration.invalidateSetupProjection();
        return net.methanium.veiled.game.admin.AdminResult.applied("RESERVATION_CLEARED");
    }

    public List<net.methanium.veiled.map.validation.ValidationIssue> validateNextRoleAssignments() {
        var pins = nextMatchRoles.snapshot();
        var participants = List.copyOf(connections.waitingRosterSnapshot().participants());
        var roster = waitingConfig().roster().configuration();
        var inputs = new PinValidationInputs(roster, participants, pins.revision());
        if (inputs.equals(pinValidationInputs)) return pinValidationIssues;
        var issues = new java.util.ArrayList<net.methanium.veiled.map.validation.ValidationIssue>();
        var identities = new java.util.HashSet<String>();
        pins.roleIds().forEach((player, role) -> {
            String reason = !participants.contains(player) ? "excluded" : !content.roles().containsKey(role)
                ? "unknown_role" : !roster.possibleRoleIds().contains(role) ? "disabled_role"
                : !identities.add(net.methanium.veiled.game.role.RoleSamplingIdentity.of(role)) ? "duplicate" : null;
            if (reason != null) issues.add(new net.methanium.veiled.map.validation.ValidationIssue(
                net.methanium.veiled.map.validation.IssueSeverity.ERROR, "game.admin_role_assignments." + reason,
                "adminRoleAssignments", List.of(knownPlayerName(player), role)));
        });
        if (issues.isEmpty() && !pins.entries().isEmpty()) {
            try {
                var definitions = pins.roleIds().values().stream().sorted().map(content::role).toList();
                if (rosterPlanner.findWithForcedRoles(roster, participants.size(), definitions).isEmpty())
                    issues.add(MatchStartupCoordinator.error("game.admin_role_assignments.infeasible", "adminRoleAssignments"));
            } catch (IllegalArgumentException invalid) {
                issues.add(MatchStartupCoordinator.error("game.admin_role_assignments.infeasible", "adminRoleAssignments"));
            }
        }
        pinValidationInputs = inputs;
        pinValidationIssues = List.copyOf(issues);
        return pinValidationIssues;
    }

    private void usingServerThread() {
        if (!server.isSameThread()) throw new IllegalStateException("Administrative mutations require server thread");
    }
    private final UpcomingMatchCartography lobbyCartography = new UpcomingMatchCartography(this);

    boolean isWaitingOperational() {
        return session() == null
            && startup.pendingMatchStart == null
            && shutdown.pendingFailedStartCleanup == null;
    }

    public boolean canOpenLobbySetup(ServerPlayer player) {
        return SetupAuthority.mayEdit(server, player, isWaitingOperational())
            && player.level() == publicLobby.currentDestination().level()
            && !mapAdmin.hasActiveSession(player.getUUID());
    }

    private void publishChangedLobbySetupAccess() {
        long tick = server.getTickCount();
        var online = new java.util.HashSet<UUID>();
        for (ServerPlayer player : server.getPlayerList().getPlayers()) {
            UUID id = player.getUUID();
            online.add(id);
            try { roomPresence.publish(player); }
            catch (RuntimeException failure) { continue; }
            ClientAccess current = new ClientAccess(canOpenLobbySetup(player), inventoryRestricted(player));
            ClientAccessDelivery delivered = lobbySetupAccess.get(id);
            boolean changed = delivered == null || !current.equals(delivered.state());
            boolean refreshDue = delivered == null || tick - delivered.sentTick() >= ACCESS_REFRESH_TICKS;
            if (!changed && !refreshDue) continue;
            if (tick < lobbyAccessRetryAfter.getOrDefault(id, Long.MIN_VALUE)) continue;
            try {
                packetSender.send(player, new net.methanium.veiled.network.payload.setup.LobbySetupAccessPayload(
                    current.setupAllowed(), current.inventoryRestricted()));
                lobbySetupAccess.put(id, new ClientAccessDelivery(current, tick));
                lobbyAccessRetryAfter.remove(id);
            } catch (RuntimeException failure) {
                lobbyAccessRetryAfter.put(id, tick + ACCESS_RETRY_TICKS);
                net.methanium.veiled.Veiled.LOGGER.warn("Could not publish lobby setup access to player {}", id, failure);
            }
        }
        lobbySetupAccess.keySet().retainAll(online);
        lobbyAccessRetryAfter.keySet().retainAll(online);
    }

    boolean hasDeliveredLobbyAccess(UUID playerId) {
        return lobbySetupAccess.containsKey(playerId);
    }

    ClientAccess deliveredLobbyAccess(UUID playerId) {
        var delivery = lobbySetupAccess.get(playerId);
        return delivery == null ? null : delivery.state();
    }

    public void sendSetupSnapshot(ServerPlayer player, UUID requestId) {
        if (!canOpenLobbySetup(player)) throw new IllegalStateException("Match setup is not available");
        roomPresence.publish(player);
        packetSender.send(player, configuration.setupSnapshot(requestId));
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
            var map = waitingConfig().mapId() == null ? null : matchMap(waitingConfig().mapId());
            var inputs = new StartCheckInputs(waitingConfig(), connections.waitingRosterSnapshot(), map, nextMatchRoles.revision());
            // Configuration and roster edits invalidate immediately. Refresh external artifacts once a second.
            if (!inputs.equals(startCheckInputs) || server.getTickCount() - startCheckTick >= 20) {
                boolean templateAvailable = map != null
                    && configuration.mapWorldState(map) == net.methanium.veiled.world.WorldState.AVAILABLE;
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
        if (privateWaitingRestricted(player)) return true;
        if (observers.ordinaryObserver(player.getUUID())) return true;
        if (ObserverInteractionPolicy.administrator(player, this)) return false;
        return !canModifyEditorWorld(player) && connections.inventoryRestricted(player);
    }

    public boolean canModifyWorld(ServerPlayer player) {
        if (isLobbyLevel(player.level())) return false;
        if (privateWaitingRestricted(player)) return false;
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

    void retryMapRecovery() { recovery.recover(); }

    public String mapRecoveryProblem(String mapId) {
        return recovery.problemForMap(mapId);
    }

    public boolean canOpenMapEditor(MapDefinition map) { return mapOperations.canOpenMapEditor(map); }

    public boolean hasDeferredMapCleanup() { return mapOperations.hasDeferredMapCleanup(); }

    public boolean canForceNightProgress() {
        GameSession active = session();
        if (!healthyMatch(active) || active.paused()) return false;
        return switch (active.phase()) {
            case NIGHT_SELECTION -> active.resolution().stable() && !active.actions().inputsFrozen();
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

    public void confirmNightResponse(UUID matchId, UUID actor, int round, long revision) {
        requireSession(matchId).confirmNightResponse(actor, round, revision);
    }
    public void answerPrompt(UUID matchId, UUID player, UUID prompt, AbilityTarget target) {
        requireSession(matchId).answerPrompt(player, prompt, target);
    }
    public void skipPrompt(UUID matchId, UUID player, UUID prompt) { requireSession(matchId).skipPrompt(player, prompt); }

    public void skipPhase() {
        var active = requireSession();
        if (!healthyMatch(active)) throw new GameRuleException("MATCH_FAULTED");
        if (active.paused()) throw new GameRuleException("MATCH_PAUSED");
        if (!active.resolution().stable()) throw new GameRuleException("RESOLUTION_UNSETTLED");
        active.skipPhase();
    }

    public void forceNightProgress() {
        GameSession active = requireSession();
        if (!healthyMatch(active)) throw new GameRuleException("MATCH_FAULTED");
        if (active.paused()) throw new GameRuleException("MATCH_PAUSED");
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

    public net.methanium.veiled.game.admin.AdminResult forceNightPlayer(UUID playerId,
            net.methanium.veiled.game.admin.AdminActor actor) {
        usingServerThread();
        GameSession active = requireSession();
        if (!healthyMatch(active)) return net.methanium.veiled.game.admin.AdminResult.rejected(
            net.methanium.veiled.game.admin.AdminResult.Code.FAILED, "match_faulted");
        if (active.phase() != net.methanium.veiled.game.MatchPhase.NIGHT_SELECTION)
            throw VeiledOperationException.translated("error.veiled.game.not_waiting_for_night_input");
        if (!active.resolution().stable()) return net.methanium.veiled.game.admin.AdminResult.rejected(
            net.methanium.veiled.game.admin.AdminResult.Code.LOCKED, "resolution_unsettled");
        var pending = active.adminDecisions().pending(playerId).stream()
            .filter(value -> value.descriptor().reference() instanceof net.methanium.veiled.game.admin.AdminDecisionRef.Night).toList();
        int[] changed = { 0 };
        active.views().mutate(() -> {
            for (var decision : pending)
                if (active.adminDecisions().emergencySkip(actor, playerId, decision.token()).changed()) changed[0]++;
        });
        return changed[0] == 0 ? net.methanium.veiled.game.admin.AdminResult.unchanged("no_missing_decisions")
            : net.methanium.veiled.game.admin.AdminResult.applied("night_skipped");
    }

    public net.methanium.veiled.game.admin.AdminResult forceNightPlayer(UUID playerId) {
        return forceNightPlayer(playerId, new net.methanium.veiled.game.admin.AdminActor(null, "server"));
    }

    GameSession requireSession() {
        GameSession active = session();
        if (active == null) throw new GameRuleException("NO_ACTIVE_GAME");
        if (active.finished() || shutdown.terminationRequested(active)) throw new GameRuleException("MATCH_TERMINATING");
        return active;
    }

    GameSession requireSession(UUID matchId) {
        GameSession active = requireSession();
        if (!active.matchId().value().equals(matchId)) throw new GameRuleException("STALE_MATCH");
        if (!healthyMatch(active)) throw new GameRuleException("MATCH_FAULTED");
        return active;
    }

    public void resynchronize(UUID playerId) {
        ServerPlayer player = server.getPlayerList().getPlayer(playerId);
        if (player != null) voice.synchronize(player);
        if (player != null) sendLifecycle(player);
        if (player != null) configuration.publishBookReference(player);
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

    public net.methanium.veiled.game.admin.AdminResult addDiscussionTime(long seconds,
            net.methanium.veiled.game.admin.AdminActor actor) {
        usingServerThread();
        var active = requireSession();
        if (!healthyMatch(active)) return net.methanium.veiled.game.admin.AdminResult.rejected(
            net.methanium.veiled.game.admin.AdminResult.Code.FAILED, "match_faulted");
        final long ticks;
        try { ticks = Math.multiplyExact(seconds, net.methanium.veiled.config.VeiledTicks.SECOND); }
        catch (ArithmeticException invalid) { return net.methanium.veiled.game.admin.AdminResult.rejected(
            net.methanium.veiled.game.admin.AdminResult.Code.INVALID, "invalid_duration"); }
        return active.extendDiscussion(ticks, actor);
    }

    public net.methanium.veiled.game.admin.AdminResult returnPlayer(UUID id) {
        usingServerThread();
        var active = session();
        var player = server.getPlayerList().getPlayer(id);
        if (active == null || active.finished() || matchTerminating() || player == null
                || active.findPlayer(id) == null || !active.player(id).connected()
                || active.positionController().assignment(id) == null || player.level() != startup.activeMatch.runtimeMap().level())
            return net.methanium.veiled.game.admin.AdminResult.rejected(
                net.methanium.veiled.game.admin.AdminResult.Code.UNAVAILABLE, "position_unavailable");
        active.positionController().forceIntoPosition(List.of(id));
        reanchorPausedParticipant(id);
        active.views().publish(id);
        return net.methanium.veiled.game.admin.AdminResult.applied("player_returned");
    }

    public void publishLifecycle(net.methanium.veiled.network.payload.match.MatchClientLifecycle lifecycle, UUID matchId) {
        boolean changed = publishedLifecycle != lifecycle || !java.util.Objects.equals(lifecycleMatchId, matchId);
        if (changed) {
            publishedLifecycle = lifecycle;
            lifecycleMatchId = matchId;
            lifecycleRevision++;
        }
        long tick = server.getTickCount();
        boolean refreshDue = lastLifecycleBroadcastTick == Long.MIN_VALUE
            || tick - lastLifecycleBroadcastTick >= LIFECYCLE_REFRESH_TICKS;
        if (!changed && !refreshDue) return;
        var payload = new net.methanium.veiled.network.payload.match.MatchLifecyclePayload(
            matchId, lifecycleRevision, lifecycle);
        for (var player : server.getPlayerList().getPlayers()) {
            try { packetSender.send(player, payload); }
            catch (RuntimeException failure) {
                net.methanium.veiled.Veiled.LOGGER.warn("Lifecycle revision {} could not be sent to {}",
                    lifecycleRevision, player.getUUID(), failure);
            }
        }
        lastLifecycleBroadcastTick = tick;
    }

    void sendLifecycle(ServerPlayer player) {
        net.fabricmc.fabric.api.networking.v1.ServerPlayNetworking.send(player,
            new net.methanium.veiled.network.payload.match.MatchLifecyclePayload(
                lifecycleMatchId, lifecycleRevision, publishedLifecycle));
    }

    UUID lifecycleMatchId() { return lifecycleMatchId; }
    void recordEndedMatch(UUID matchId) {
        configuration.retainResultReference(matchId);
        if (!java.util.Objects.equals(lifecycleMatchId, matchId)) {
            lifecycleMatchId = matchId;
            lifecycleRevision++;
        }
        lastLifecycleBroadcastTick = Long.MIN_VALUE;
    }
    public java.util.Optional<MatchTerminationStatus> terminationStatus() { return shutdown.terminationStatus(); }
    public record EvacuationStatus(UUID playerId, MatchId matchId, String dimension, boolean online) {}
    public List<EvacuationStatus> pendingEvacuations() { return observerCoordinator.pendingEvacuations(); }
    public boolean waitingPublicationPending() { return shutdown.waitingPublicationPending(); }

    public void finishSession(GameSession finished) { shutdown.finishSession(finished); }

    public GameStartCheck checkStart() { return startup.checkStart(); }

    public List<String> startErrors() { return startup.startErrors(); }

    void requireWaiting() {
        if (configuration.saving() || hostedMaps != null && hostedMaps.blocked()) throw VeiledOperationException.translated("error.veiled.setup.saving");
        requireWaitingState();
    }

    void requireWaitingState() {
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
        stopping = true;
        RuntimeException aggregate = null;
        for (Runnable step : List.<Runnable>of(
            tutorials::shutdown,
            rosterAllocator::close,
            publicLobby::beginShutdown,
            publishedCartography::close,
            panoramaService::close,
            assetSendScheduler::close,
            waitingVoice::close,
            packageExports::terminate,
            shutdown::shutdown,
            recaps::close,
            this::evacuateSpatialRuntimes,
            publicLobby::finishShutdown,
            locatorPolicy::restore,
            voice::shutdown,
            worldHost::shutdown,
            () -> { if (hostedMaps != null) hostedMaps.close(); },
            configuration::closeStorage,
            () -> net.methanium.veiled.server.spatial.VoiceRoutingRegistry.closeServer(server),
            () -> {
                int discarded = nextTick.clear(server);
                if (discarded != 0) {
                    net.methanium.veiled.Veiled.LOGGER.warn(
                        "Discarded {} Veiled next-tick task(s) during server shutdown", discarded);
                }
            })) {
            try { step.run(); }
            catch (RuntimeException failure) {
                if (aggregate == null) aggregate = new RuntimeException("Veiled cleanup failed");
                aggregate.addSuppressed(failure);
            }
        }
        if (aggregate != null) throw aggregate;
    }

    private void evacuateSpatialRuntimes() {
        RuntimeException failure = null;
        for (var player : List.copyOf(server.getPlayerList().getPlayers())) {
            if (!net.methanium.veiled.world.RuntimeDimensionIds.isRuntime((net.minecraft.server.level.ServerLevel) player.level())) continue;
            try {
                enterLobby(player);
                ((net.methanium.veiled.mixin.PlayerListDataAccess) server.getPlayerList()).veiled$playerDataStorage().save(player);
            } catch (RuntimeException failed) { failure = shutdown.appendFailure(failure, failed); }
        }
        if (failure != null) throw failure;
    }

    public net.minecraft.resources.ResourceKey<net.minecraft.world.level.Level> lobbyDimension() {
        return publicLobby.currentDestination().level().dimension();
    }

    public boolean hasMapPreview(UUID playerId) { return previews.hasMapPreview(playerId); }

    public void exitMapPreview(UUID playerId) { previews.exitMapPreview(playerId); }

    public void queuePlayerInitialization(ServerPlayer player) { connections.queuePlayerInitialization(player); }

    public void onDisconnectEvent(ServerPlayer player) {
        recaps.disconnected(player.getUUID());
        scenes.disconnect(player);
        tutorials.suspend(player.getUUID());
        net.methanium.veiled.server.spatial.VoiceRoutingRegistry.forServer(server).disconnect(player);
        spatialContexts.disconnect(player);
        publicLobby.readyLobby().ifPresent(runtime -> runtime.forget(player));
        UUID id = player.getUUID();
        lobbySetupAccess.remove(id);
        lobbyAccessRetryAfter.remove(id);
        itemThrows.discard(id);
        observerCoordinator.disconnected(player);
        connections.onDisconnectEvent(player);
    }

}
