package net.methanium.veiled.server;
import net.methanium.veiled.server.hosting.map.HostedMapService;

import net.methanium.veiled.server.assembly.AssemblyRollback;
import net.methanium.veiled.server.assembly.ServerStorageServices;
import net.methanium.veiled.server.lifecycle.MatchRuntimeOwner;
import net.methanium.veiled.server.match.MatchPortalOperations;

import net.methanium.veiled.game.mechanics.meeting.HandStateService;

import net.methanium.veiled.game.session.error.GameRuleException;

import net.methanium.veiled.server.item.physical.*;

import net.methanium.veiled.game.content.*;
import net.methanium.veiled.game.session.state.*;

import net.methanium.veiled.server.diagnostic.*;

import net.methanium.veiled.server.admin.*;

import net.methanium.veiled.server.connection.*;
import net.methanium.veiled.server.match.*;
import net.methanium.veiled.server.observer.*;
import net.methanium.veiled.server.presentation.*;
import net.methanium.veiled.server.runtime.*;
import net.methanium.veiled.server.setup.*;

import net.methanium.veiled.infrastructure.acoustic.runtime.AcousticMode;
import net.methanium.veiled.server.observer.ObserverCoordinator;

import java.util.List;
import java.util.UUID;
import java.util.Map;

import net.methanium.veiled.config.model.WaitingRosterConfigurationEditor;
import net.methanium.veiled.config.persistence.ConfigStore;
import net.methanium.veiled.config.model.WaitingConfig;
import net.methanium.veiled.debug.MatchAuditStore;
import net.methanium.veiled.game.session.state.GameSession;
import net.methanium.veiled.game.session.state.MatchId;
import net.methanium.veiled.game.content.ContentCatalog;
import net.methanium.veiled.game.session.state.GameState;
import net.methanium.veiled.game.content.role.roster.search.RosterAllocator;
import net.methanium.veiled.game.content.role.roster.search.RosterConfigurationValidator;
import net.methanium.veiled.game.content.role.roster.search.RosterPlanner;
import net.methanium.veiled.game.content.role.roster.search.RosterAnalysisService;
import net.methanium.veiled.game.content.role.synergy.RoleSynergyValidator;
import net.methanium.veiled.server.match.MinecraftPresentation;
import net.methanium.veiled.map.authoring.MapAdministrationService;
import net.methanium.veiled.map.authoring.MapEditorService;
import net.methanium.veiled.map.runtime.EditorRuntimeRegistry;
import net.methanium.veiled.map.runtime.MapEditorWorldController;
import net.methanium.veiled.map.persistence.MapRepository;
import net.methanium.veiled.map.persistence.MapRevisionCommitter;
import net.methanium.veiled.map.persistence.MapSaveRecovery;
import net.methanium.veiled.map.persistence.MapSaveTransactionStore;
import net.methanium.veiled.infrastructure.world.preparation.MinecraftWorldHost;
import net.methanium.veiled.infrastructure.world.WorldHost;
import net.methanium.veiled.infrastructure.world.template.WorldTemplateStore;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerPlayer;
import net.methanium.veiled.infrastructure.voice.VoicePolicyService;

public final class GameManager {
    private ServerNextTickQueue nextTick;
    MatchRuntimeOwner matchRuntime;
    MatchStartupCoordinator startup;
    public MatchStartupCoordinator startup() { return startup; }
    private MatchPortalOperations matchPortals;
    public MatchPortalOperations matchPortals() { return matchPortals; }
    MatchShutdownCoordinator shutdown;
    public MatchShutdownCoordinator shutdownCoordinator() { return shutdown; }
    private MatchActionAdmission matchActions;
    public MatchActionAdmission matchActions() { return matchActions; }
    WaitingConfigurationCoordinator configuration;
    public WaitingConfigurationCoordinator configuration() { return configuration; }
    WaitingRoomCoordinator roomPresence;
    public WaitingRoomCoordinator roomPresence() { return roomPresence; }
    WaitingVoiceService waitingVoice;
    private PublishedCartographyService publishedCartography;
    public PublishedCartographyService publishedCartography() { return publishedCartography; }
    net.methanium.veiled.hosting.catalogue.release.InstalledMapSelection hostedSelection() { return hostedMaps.snapshot().selection(); }
    public void bindWaitingVoice(de.maxhenkel.voicechat.api.VoicechatServerApi api) { if (api != null) waitingVoice.bind(api); }
    private SetupApplicationService setupApplications;
    public SetupApplicationService setupApplications() { return setupApplications; }
    private SetupAvailabilityService setupAccess;
    public SetupAvailabilityService setupAccess() { return setupAccess; }
    PlayerConnectionCoordinator connections;
    public PlayerConnectionCoordinator connections() { return connections; }
    MapPreviewCoordinator previews;
    public MapPreviewCoordinator previews() { return previews; }
    MapOperationsCoordinator mapOperations;
    final MinecraftServer server;
    private net.methanium.veiled.server.recap.ServerRecapDelivery recaps;
    public net.methanium.veiled.server.recap.ServerRecapDelivery recaps() { return recaps; }
    private ServerDiagnostics diagnostics;
    private RuntimeDiagnostics runtimeDiagnostics;
    public RuntimeDiagnostics runtimeDiagnostics() { return runtimeDiagnostics; }
    final MatchLocatorPolicy locatorPolicy = new MatchLocatorPolicy();
    private final net.methanium.veiled.server.audience.MatchAudienceService observers = new net.methanium.veiled.server.audience.MatchAudienceService();
    private final PlayerVisibilityService visibility = new PlayerVisibilityService(observers);
    ObserverCoordinator observerCoordinator;
    private net.methanium.veiled.server.observer.ObserverInteractionServices observerInteractions;
    public net.methanium.veiled.server.observer.ObserverInteractionServices observerInteractions() { return observerInteractions; }
    public ObserverCoordinator observerLifecycle() { return observerCoordinator; }
    private net.methanium.veiled.server.observer.ObserverReferenceService observerReferences;
    public net.methanium.veiled.server.observer.ObserverReferenceService observerReferences() { return observerReferences; }
    PlayerTabPresentationService tabs;

    final HandStateService hands = new HandStateService();
    private final net.methanium.veiled.server.item.physical.MatchThrowService itemThrows =
        new net.methanium.veiled.server.item.physical.MatchThrowService();
    VoicePolicyService voice;
    WaitingRosterStore waitingRosterStore;
    ConfigStore configStore;
    private final net.methanium.veiled.server.hosting.HostedServerContext hostedContext;
    HostedMapService hostedMaps;
    private net.methanium.veiled.map.persistence.PanoramaStore panoramas;
    private PanoramaService panoramaService;
    private AssetSendScheduler assetSendScheduler;
    public AssetSendScheduler assetSendScheduler() { return assetSendScheduler; }
    public PanoramaService panoramaService() { return panoramaService; }
    private MapPackageExportService packageExports;
    public MapPackageExportService packageExports() { return packageExports; }
    private volatile boolean stopping;
    private boolean assembled;
    WaitingRoster waitingRoster;
    MapRepository maps;
    private MatchMapSourceAccess matchMapSources;
    public MatchMapSourceAccess matchMapSources() { return matchMapSources; }
    MapAdministrationService mapAdmin;
    MapEditorWorldController editorWorlds;
    EditorRuntimeRegistry editorRuntimes;
    private EditorAcousticOperations editorAcoustics;
    private PlayerWorldAccess worldAccess;
    public PlayerWorldAccess worldAccess() { return worldAccess; }
    private LobbyRuntimeAccess lobbyAccess;
    public LobbyRuntimeAccess lobbyAccess() { return lobbyAccess; }
    public EditorAcousticOperations editorAcoustics() { return editorAcoustics; }
    WorldHost worldHost;
    private net.methanium.veiled.server.lobby.PublicLobbyCoordinator publicLobby;
    private net.methanium.veiled.server.lobby.LobbyReleaseStore lobbyReleases;
    private net.methanium.veiled.server.lobby.LobbyReleaseAdministration lobbyReleaseAdministration;
    public net.methanium.veiled.server.lobby.LobbyReleaseAdministration lobbyReleaseAdministration() { return lobbyReleaseAdministration; }
    private java.nio.file.Path worldConfigPath;
    private final net.methanium.veiled.server.spatial.PlayerSpatialContexts spatialContexts = new net.methanium.veiled.server.spatial.PlayerSpatialContexts();
    private net.methanium.veiled.server.spatial.PlayerSceneTransitionService scenes;
    public boolean eligibleForNextMatch(UUID player) {
        return !mapAdmin.hasActiveSession(player) && !previews.hasMapPreview(player);
    }
    public net.methanium.veiled.server.spatial.PlayerSpatialContexts spatialContexts() { return spatialContexts; }
    public net.methanium.veiled.server.lobby.PublicLobbyCoordinator publicLobby() { return publicLobby; }
    public net.methanium.veiled.server.spatial.PlayerSceneTransitionService scenes() { return scenes; }
    net.methanium.veiled.server.lobby.LobbyReleaseStore lobbyReleases() { return lobbyReleases; }
    WorldTemplateStore templateStore;
    net.methanium.veiled.infrastructure.acoustic.storage.AcousticArtifactStore acousticArtifacts;
    GameSessionFactory sessions;
    ContentCatalog content;
    RosterAllocator rosterAllocator;
    RosterPlanner rosterPlanner;
    RosterConfigurationValidator rosterConfigurationValidator;
    RosterAnalysisService rosterAnalysis;
    RoleSynergyValidator roleSynergyValidator;
    WaitingRosterConfigurationEditor rosterEditor;
    net.methanium.veiled.config.presets.MatchPresetRepository matchPresets;

    public record FailedStartCleanupStatus(MatchId matchId, String runtimeId, int failures,
            long queuedTicks, long nextRetryTicks, String lastFailure) {}
    public record AncillaryCleanupStatus(MatchId matchId, int failures, long queuedTicks,
            long nextRetryTicks, List<String> pendingSteps, String lastFailure) {}

    private LobbySetupAccessPublisher lobbySetupAccess;
    private net.methanium.veiled.server.lifecycle.ServerOperationalSupervisor supervisor;
    private MatchAdministrationServices matchAdministration;
    public MatchAdministrationServices matchAdministration() { return matchAdministration; }
    private final CommandVisibilitySynchronizer commandVisibility = new CommandVisibilitySynchronizer();
    private MatchClientLifecyclePublisher lifecycle;
    public MatchClientLifecyclePublisher lifecycle() { return lifecycle; }
    MatchPacketSender packetSender = net.fabricmc.fabric.api.networking.v1.ServerPlayNetworking::send;
    private NextMatchRoleAdministration nextMatchRoles;
    public NextMatchRoleAdministration nextMatchRoles() { return nextMatchRoles; }
    private MapSaveRecovery recovery;
    net.methanium.veiled.map.persistence.MapStorageCoordinator mapStorage;
    net.methanium.veiled.map.persistence.MapDeletionTransactionStore deletionTransactions;
    MapSaveTransactionStore mapSaveTransactions;
    MapRecoveryCoordinator mapRecovery;

    public void completeAssembly() {
        if (assembled || supervisor == null || worldHost == null || configuration == null || editorWorlds == null
                || observerCoordinator == null || scenes == null)
            throw new IllegalStateException("Manager services are incomplete or already installed");
        if (hostedMaps != null) hostedMaps.bind(new HostedMapService.Capabilities(this::roomEpoch, this::isWaitingOperational,
            configuration, (player, payload) -> packetSender.send(player, payload)));
        assembled = true;
    }
    void startHostedAdvertisement() { if (hostedMaps != null) hostedMaps.start(); }
    public boolean installedSources() { return hostedContext != null; }
    public void selectHostedMap(ServerPlayer actor, net.methanium.veiled.network.payload.setup.map.SelectHostedMapPayload command) {
        if (hostedMaps != null) hostedMaps.select(actor, command);
    }
    public void cancelHostedMap(ServerPlayer actor,net.methanium.veiled.network.payload.setup.map.HostedMapProgressPayload.Cancel command){if(hostedMaps!=null)hostedMaps.cancel(actor,command);}
    public boolean privateWaitingRestricted(ServerPlayer player) {
        return installedSources() && !roomPresence.active(player.getUUID());
    }
    UUID hostedOwner() { return hostedContext.owner(); }
    boolean stopping() { return stopping; }
    public UUID roomEpoch() { return roomPresence.epoch(); }
    void setupDisconnected(UUID player) { setupApplications.disconnected(player); configuration.disconnected(player); }
    UUID lastReferenceMatchId() { return configuration.lastReferenceMatchId(); }

    void requireEditableSources() {
        if (installedSources()) throw new IllegalStateException("Installed packages cannot be edited or deleted");
        packageExports.requireIdle();
    }

    public GameManager(MinecraftServer server, net.methanium.veiled.server.hosting.HostedServerContext context) {
        this.server = java.util.Objects.requireNonNull(server);
        this.hostedContext = context;
    }

    public void installServices(AssemblyRollback rollback,
            net.methanium.veiled.server.assembly.ContentServices contentServices,
            net.methanium.veiled.server.assembly.StorageServices storageServices,
            net.methanium.veiled.map.persistence.MapStorageCoordinator mapStorage, HostedMapService hostedMaps,
            net.methanium.veiled.server.assembly.WorldServices world,
            net.methanium.veiled.server.assembly.EditorServices editor, MatchRuntimeOwner runtime,
            ServerNextTickQueue nextTick) {
        if (matchRuntime != null) throw new IllegalStateException("Manager services already installed");
        var server = this.server;
        var context = this.hostedContext;
        this.matchRuntime = java.util.Objects.requireNonNull(runtime);
        shutdown = new MatchShutdownCoordinator(this);
        matchActions = new MatchActionAdmission(this::session, shutdown::terminationRequested, this::healthyMatch);
        roomPresence = new WaitingRoomCoordinator(this);
        waitingVoice = new WaitingVoiceService(server, context != null, roomPresence, player -> {
            var pending = matchRuntime.pending();
            return pending != null && pending.participants().contains(player);
        }, player -> observerCoordinator.pendingEvacuation(player));
        publishedCartography = new PublishedCartographyService(new PublishedCartographyService.Inputs(server, context != null,
            () -> matchMapSources.matchMaps(), () -> configuration.waitingConfigRevision(),
            () -> configuration.waitingConfig().mapId(), player -> setupAccess.canOpenLobbySetup(player),
            () -> hostedMaps == null ? null : hostedMaps.snapshot().selection(),
            () -> hostedMaps == null ? null : hostedMaps.source(), this::roomEpoch,
            (player, payload) -> packetSender.send(player, payload), () -> assetSendScheduler));
        rollback.own(() -> { publishedCartography.close(); return true; });
        setupApplications = new SetupApplicationService(this);
        connections = new PlayerConnectionCoordinator(this);
        previews = new MapPreviewCoordinator(new MapPreviewCoordinator.Inputs(server, this::requireWaiting, context != null,
            () -> mapAdmin, () -> editorWorlds, storageServices.maps(), world.host(), world.lobbyReleases(), () -> scenes));
        mapOperations = new MapOperationsCoordinator(this);
        lobbyCartography = new UpcomingMatchCartography(server, () -> {
            var map = configuration.waitingConfig().mapId();
            return map == null ? null : matchMapSources.matchMap(map);
        }, player -> mapAdmin.hasActiveSession(player), this::isActiveMatchLevel, () -> assetSendScheduler);
        this.nextTick = nextTick;
        this.tabs = new PlayerTabPresentationService(server, this::session, observers, this::roomEpoch, matchRuntime::active);
        this.hostedMaps = hostedMaps;
        this.configuration = new WaitingConfigurationCoordinator(this, hostedMaps);
        rollback.own(() -> { configuration.closeStorage(); return true; });
        this.mapStorage = mapStorage;
        matchPortals = new MatchPortalOperations(() -> matchRuntime.active(), this::playerInputsAllowed, observers::observing);
        lifecycle = new MatchClientLifecyclePublisher(server, (player, payload) -> packetSender.send(player, payload),
            configuration::retainResultReference);
        lobbySetupAccess = new LobbySetupAccessPublisher(server, roomPresence::publish,
            player -> setupAccess().canOpenLobbySetup(player), player -> worldAccess().inventoryRestricted(player), (player, payload) -> packetSender.send(player, payload));
        this.matchAdministration = new MatchAdministrationServices(server, this::session, this::requireSession,
            this::healthyMatch, this::matchTerminating, this::usingServerThread, itemThrows,
            player -> matchRuntime.active() != null && player.level() == matchRuntime.active().runtimeMap().level());
        recaps = new net.methanium.veiled.server.recap.ServerRecapDelivery(this, server);
        diagnostics = ServerRuntime.diagnostics(server);
        configStore = storageServices.config();
        waitingRosterStore = storageServices.rosterStore();
        waitingRoster = storageServices.roster();
        MinecraftPresentation.clearStaleMatchTeam(server);
        boolean hasPersistedWaitingConfig = storageServices.persistedWaiting();
        WaitingConfig loadedWaiting = storageServices.waiting();
        content = contentServices.content();
        rosterEditor = contentServices.editor();
        rosterPlanner = contentServices.planner();
        rosterAllocator = contentServices.allocator();
        rosterAnalysis = contentServices.analysis();
        rosterConfigurationValidator = contentServices.validator();
        roleSynergyValidator = contentServices.synergy();
        nextMatchRoles = new NextMatchRoleAdministration(server, waitingRoster, content, rosterPlanner,
            configuration, connections, () -> matchRuntime.pending() != null, this::session);
        var paths = storageServices.paths();
        matchPresets = new net.methanium.veiled.config.presets.MatchPresetRepository(paths.configDir().resolve("veiled/match-presets.json"));
        panoramas = new net.methanium.veiled.map.persistence.PanoramaStore(
            (paths.storageRoot() == null ? paths.gameDir() : paths.storageRoot()).resolve("media/panoramas"));
        maps = storageServices.maps();
        matchMapSources = new MatchMapSourceAccess(maps, context != null,
            () -> hostedMaps == null ? null : hostedMaps.source(),
            () -> hostedMaps == null ? null : hostedMaps.snapshot().selection(),
            this::storageWorldHost, this::storageTemplates, this::storageRecovery);
        if (hostedMaps != null) loadedWaiting = hostedMaps.snapshot().config();
        if (hasPersistedWaitingConfig) configuration.validatePersistedWaitingConfiguration(loadedWaiting);
        configuration.initializeWaitingConfig(loadedWaiting, hostedMaps == null ? 0 : hostedMaps.snapshot().configRevision());
        worldConfigPath = paths.worldConfigPath();
        var stores = storageServices.stores();
        templateStore = stores.templates();
        acousticArtifacts = stores.acoustics();
        mapSaveTransactions = stores.saves();
        packageExports = new MapPackageExportService(server, maps, paths.mapsDir(), paths.worldRoot(), panoramas,
            mapSaveTransactions, this::installedSources, () -> stopping, mapOperations::canReloadMaps);
        deletionTransactions = storageServices.deletions();
        net.methanium.veiled.Veiled.LOGGER.info(
            "Map discovery: published={}, drafts={}, legacy={}, problems={}",
            maps.all().size(), maps.validDraftCount(), maps.legacyMaps().size(), maps.loadProblems().size());
        worldHost = world.host();
        lobbyReleases = world.lobbyReleases();
        recovery = world.recovery();
        mapRecovery = world.mapRecovery();
        publicLobby = world.publicLobby();
        lobbyAccess = new LobbyRuntimeAccess(publicLobby, previews);
        scenes = new net.methanium.veiled.server.spatial.PlayerSceneTransitionService(server, publicLobby, spatialContexts,
            context == null ? null : connections::prepareWaitingPlayer);
        ((MinecraftWorldHost) worldHost).configureScenes(scenes);
        voice = new VoicePolicyService(server, observers);
        sessions = new GameSessionFactory(server, hands, worldHost, context == null ? MatchAuditStore.defaultStore()
            : new MatchAuditStore(context.storage().auditLogs()), voice, content, rosterAnalysis);
        startup = new MatchStartupCoordinator(this, new MatchStartupCoordinator.Runtime(server, worldHost, matchRuntime,
            matchMapSources, sessions, locatorPolicy, roomPresence, waitingVoice, () -> scenes,
            this::requireWaiting, this::eligibleForNextMatch, shutdown,
            configuration::markBookReferenceDirty, nextMatchRoles::consume));
        editorRuntimes = editor.runtimes();
        var mapEditor = editor.editor();
        mapAdmin = new MapAdministrationService(mapEditor,
            () -> context == null && !packageExports.inProgress() && isWaitingOperational());
        editorWorlds = new MapEditorWorldController(server, nextTick, mapAdmin, maps, worldHost,
             new MapRevisionCommitter(worldHost, acousticArtifacts, mapSaveTransactions, mapStorage, server,
                mapRecovery,
                net.methanium.veiled.map.publication.PublicationFaultInjector.NONE), editorRuntimes, panoramas);
        worldAccess = new PlayerWorldAccess(editorRuntimes, mapAdmin, lobbyAccess, observers, connections,
            this::privateWaitingRestricted, this::isActiveMatchLevel, player -> ObserverInteractionPolicy.administrator(player, this));
        observerCoordinator = ObserverAssembly.create(server, observers, visibility, tabs, this::requireSession,
            () -> matchRuntime.active(), mapAdmin, editorWorlds, previews, scenes, roomPresence, connections,
            voice::publishModeration, this::refreshObserverVoice);
        observerInteractions = new net.methanium.veiled.server.observer.ObserverInteractionServices(server, this::roomEpoch, this::session,
            observers, this::isActiveMatchLevel, observerCoordinator::pendingEvacuation, shutdown::terminationRequested);
        observerReferences = new net.methanium.veiled.server.observer.ObserverReferenceService(observerInteractions,
            id -> observerCoordinator.toolkit().binding(id));
        editorAcoustics = new EditorAcousticOperations(editorRuntimes, mapAdmin, worldHost,
            worldAccess::canModifyEditorWorld, () -> matchRuntime.active(), connections::knownPlayerName,
            (player, pos) -> matchPortals.mayUseMatchPortal(player, player.level(), pos));
        lobbyReleaseAdministration = new net.methanium.veiled.server.lobby.LobbyReleaseAdministration(
            this::requireWaiting, mapOperations::requireNoMapPreview, mapOperations::requireUnusedMapId,
            editorWorlds, maps, mapAdmin, mapStorage, mapSaveTransactions, lobbyReleases, worldHost, worldConfigPath, server);
        runtimeDiagnostics = new RuntimeDiagnostics(worldHost, editorWorlds, previews, recovery, startup, shutdown,
            this::session, this::isWaitingOperational, nextTick::size, this::runtimeDiagnosticStatus);
        spatialAssets = new SpatialAssetRequests(spatialContexts, previews, publicLobby, this::session, lobbyCartography);
        setupAccess = new SetupAvailabilityService(server, this::isWaitingOperational, () -> session() != null,
            () -> matchRuntime.pending() != null, () -> shutdown.pendingFailedStartCleanup != null,
            publicLobby, mapAdmin, editorWorlds, previews, shutdown, configuration, matchMapSources,
            connections, nextMatchRoles, startup, roomPresence, (player, payload) -> packetSender.send(player, payload));
        assetSendScheduler = new AssetSendScheduler(server);
        panoramaService = new PanoramaService(this,mapEditor,panoramas,
            paths.panoramaUploadDir());
        supervisor = new net.methanium.veiled.server.lifecycle.ServerOperationalSupervisor(server, diagnostics,
            new net.methanium.veiled.server.lifecycle.ServerOperationalSupervisor.Operations(
                roomPresence::enforceWaiting, waitingVoice::refresh, tick -> itemThrows.cleanup(session(), tick),
                lobbyCartography::tick, worldHost::tick, publicLobby::tick, scenes::tick, this::tickMapServices,
                startup::finishPendingMatchStart, this::tickPreviewServices, connections::processPendingConnections,
                observerCoordinator::tick, lobbySetupAccess::publish, publishedCartography::tick, connections::enforceInventories,
                this::session, this::tickActiveMatch, matchAdministration::hasPauseGuard, matchAdministration::enforcePause,
                matchAdministration::clearPauseGuard, shutdown::terminationRequested, this::tickWaitingServices,
                this::tickPortalServices, active -> MapBoundaryController.enforce(server, active, matchRuntime.active().runtimeMap()),
                this::tickAcousticsFor, () -> commandVisibility.synchronize(server)),
            new net.methanium.veiled.server.lifecycle.ServerOperationalSupervisor.Recovery(
                configuration::tickPersistence, hostedMaps == null ? null : hostedMaps::tickPersistence,
                () -> net.methanium.veiled.server.photography.PhotoStorageLease.drainCompletions(session()), recaps::tick,
                shutdown::tickTermination, shutdown::retryFailedStartCleanup, shutdown::retryDetachedCleanups,
                this::reconcileClientState, panoramaService::tick, assetSendScheduler::tick,
                hostedMaps == null ? null : hostedMaps::publishProgress));
    }

    private RuntimeDiagnostics.OperationalStatus runtimeDiagnosticStatus() {
        return new RuntimeDiagnostics.OperationalStatus(supervisor.failures(), supervisor.lastFailure(), matchRuntime.faultedMatchId(), matchRuntime.faultedReason());
    }

    private WorldHost storageWorldHost() { return worldHost; }
    private WorldTemplateStore storageTemplates() { return templateStore; }
    private MapSaveRecovery storageRecovery() { return recovery; }

    public void tick() { supervisor.tick(); }

    private void reconcileClientState(long tick) {
        var active = session();
        var lifecycle = active == null
            ? shutdown.pendingFailedStartCleanup != null
                ? net.methanium.veiled.network.payload.match.MatchClientLifecycle.RETURNING_TO_LOBBY
                : net.methanium.veiled.network.payload.match.MatchClientLifecycle.WAITING
            : active.finished() || shutdown.terminationRequested(active)
                ? net.methanium.veiled.network.payload.match.MatchClientLifecycle.RETURNING_TO_LOBBY
                : active.phase() == net.methanium.veiled.game.session.state.MatchPhase.GAME_END
                    ? net.methanium.veiled.network.payload.match.MatchClientLifecycle.GAME_END
                    : net.methanium.veiled.network.payload.match.MatchClientLifecycle.ACTIVE;
        this.lifecycle.publish(lifecycle, active == null ? this.lifecycle.matchId() : active.matchId().value());
        if (active != null) {
            if (configuration.bookReferencePublicationDue(tick)) {
                net.methanium.veiled.server.lifecycle.ServerOperationalSupervisor.recover(diagnostics, "active-book-reference", configuration::publishBookReference);
            }
        } else {
            configuration.publishPendingConfiguration(tick);
        }
    }

    private void tickActiveMatch(GameSession active, long tick) {
        if (active.finished() || shutdown.terminationRequested(active)
                || active.matchId().value().equals(matchRuntime.faultedMatchId())) return;
        var owned = matchRuntime.active();
        if (owned == null || owned.session() != active) {
            net.methanium.veiled.Veiled.LOGGER.error("Refusing to tick match without its runtime: {}", active.matchId());
            return;
        }
        try (var scope = diagnostics == null ? null : diagnostics.enter(net.methanium.veiled.debug.performance.PerformanceStage.SERVER_ACTIVE_MATCH)) {
            active.tick(tick);
        } catch (RuntimeException failure) {
            if (diagnostics != null) diagnostics.failure(net.methanium.veiled.debug.performance.PerformanceStage.SERVER_ACTIVE_MATCH, failure);
            if (matchRuntime.active() == owned)
                matchRuntime.markFaulted(active.matchId().value(), MatchShutdownCoordinator.summarizeFailure(failure));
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
        if (tick % 200 == 0) runtimeDiagnostics.verifyWaitingOwnership("waiting");
        configuration.flushRoleSetupChanges();
        supervisor.subsystem(net.methanium.veiled.debug.performance.PerformanceStage.SERVER_WAITING_COMMAND_VISIBILITY, () -> commandVisibility.synchronize(server));
    }

    private void tickPortalServices(GameSession active) {
        if (matchRuntime.active().portalStates() != null) {
            matchRuntime.active().portalStates().synchronize(active.phase());
            matchRuntime.active().portalStates().reconcilePhysicalStates();
        }
        if (matchRuntime.active().portalAccess() != null)
            matchRuntime.active().portalAccess().synchronize(matchRuntime.active().portalStates(), active.phase());
    }

    private void tickAcousticsFor(GameSession active) {
        if (active.phase() == net.methanium.veiled.game.session.state.MatchPhase.GAME_END) {
            var schedule = active.matchEnd().schedule();
            double progress = schedule == null ? 1 : schedule.lastRevealOffset() == 0 ? 1
                : Math.clamp((double) (active.currentTick() - active.matchEnd().startedTick()) / schedule.lastRevealOffset(), 0, 1);
            matchRuntime.active().runtime().acoustics().terminal(progress, active.config().matchEndAudio());
        }
        AcousticMode acousticMode = switch (active.phase()) {
            case NIGHT_SELECTION, NIGHT_RESOLUTION -> AcousticMode.NIGHT;
            default -> AcousticMode.DAY;
        };
        tickAcoustics(acousticMode);
        net.methanium.veiled.server.match.MatchAcousticCoordinator.publish(roomEpoch(), active.matchId().value(),
            matchRuntime.active().runtime().acoustics().contextId(), spatialContexts,
            net.methanium.veiled.server.spatial.VoiceRoutingRegistry.forServer(server).snapshot(), active.currentTick());
    }


    public net.methanium.veiled.server.audience.MatchAudienceService observers() { return observers; }
    public PlayerVisibilityService visibility() { return visibility; }
    public boolean isActiveMatchLevel(net.minecraft.world.level.Level level) {
        return matchRuntime.active() != null && matchRuntime.active().runtimeMap().level() == level;
    }

    private void tickAcoustics(AcousticMode mode) {
        matchRuntime.active().runtime().acoustics().tick(session().players().stream()
            .map(player -> server.getPlayerList().getPlayer(player.id())).filter(java.util.Objects::nonNull).toList(),
            observerCoordinator.players(net.methanium.veiled.server.audience.ObserverMode.NORMAL),
            observerCoordinator.players(net.methanium.veiled.server.audience.ObserverMode.ADMIN), mode);
    }

    void refreshObserverVoice() {
        if (matchRuntime.active() == null) return;
        net.methanium.veiled.server.spatial.VoiceRoutingRegistry.forServer(server).synchronize(
            matchRuntime.active().runtime().acoustics().contextId(),
            session().players().stream().map(player -> server.getPlayerList().getPlayer(player.id()))
                .filter(java.util.Objects::nonNull).filter(player -> isActiveMatchLevel(player.level())).toList(),
            observerCoordinator.players(net.methanium.veiled.server.audience.ObserverMode.NORMAL),
            observerCoordinator.players(net.methanium.veiled.server.audience.ObserverMode.ADMIN));
    }
    public HandStateService hands() { return hands; }
    public net.methanium.veiled.server.item.physical.MatchThrowService itemThrows() { return itemThrows; }
    public VoicePolicyService voice() { return voice; }
    public GameState state() { return session() == null ? GameState.WAITING : GameState.PLAYING; }
    public GameSession session() { return matchRuntime.active() == null ? null : matchRuntime.active().session(); }
    public boolean matchMutationsAllowed(GameSession active) {
        return healthyMatch(active);
    }
    public boolean healthyMatch(GameSession active) {
        return active != null && active == session() && !active.finished() && !shutdown.terminationRequested(active)
            && !active.matchId().value().equals(matchRuntime.faultedMatchId())
            && active.resolution().status() != net.methanium.veiled.game.mechanics.resolution.ResolutionStatus.FAILED;
    }
    public boolean playerInputsAllowed(GameSession active) { return healthyMatch(active) && !active.paused(); }
    public boolean pausedParticipant(UUID id) {
        var active = session();
        return active != null && active.paused() && active.findPlayer(id) != null;
    }
    void releasePause(GameSession active) {
        if (active != session()) return;
        active.leavePauseForGameEnd();
        matchAdministration.clearPauseGuard();
    }

    public boolean matchFaulted() {
        var active = session();
        return active != null && (active.matchId().value().equals(matchRuntime.faultedMatchId())
            || active.resolution().status() == net.methanium.veiled.game.mechanics.resolution.ResolutionStatus.FAILED);
    }
    public boolean matchTerminating() { return session() != null && shutdown.terminationRequested(session()); }

    private void usingServerThread() {
        if (!server.isSameThread()) throw new IllegalStateException("Administrative mutations require server thread");
    }
    private UpcomingMatchCartography lobbyCartography;
    private SpatialAssetRequests spatialAssets;
    public SpatialAssetRequests spatialAssets() { return spatialAssets; }

    public boolean isWaitingOperational() {
        return session() == null
            && matchRuntime.pending() == null
            && shutdown.pendingFailedStartCleanup == null;
    }

    public record WaitingPlayerStatus(UUID playerId, String name, JoinState state, boolean online, boolean included) {}


    public MapRepository maps() { return maps; }
    public MapAdministrationService mapAdmin() { return mapAdmin; }
    public MapOperationsCoordinator mapOperations() { return mapOperations; }




    GameSession requireSession() {
        GameSession active = session();
        if (active == null) throw new GameRuleException("NO_ACTIVE_GAME");
        if (active.finished() || shutdown.terminationRequested(active)) throw new GameRuleException("MATCH_TERMINATING");
        return active;
    }

    void requireWaiting() {
        if (configuration.saving() || hostedMaps != null && hostedMaps.blocked()) throw VeiledOperationException.translated("error.veiled.setup.saving");
        requireWaitingState();
    }

    void requireWaitingState() {
        if (isWaitingOperational()) return;
        if (session() != null) throw new GameRuleException("WAITING_STATE_REQUIRED");
        if (matchRuntime.pending() != null) throw VeiledOperationException.translated("error.veiled.map.match_map_still_loading");
        throw VeiledOperationException.translated("error.veiled.match.cleanup_pending",
            shutdown.failedStartCleanupStatus().orElseThrow().runtimeId());
    }

    void runNextTickTasks() { nextTick.runScheduled(server); }


    public void shutdown() {
        stopping = true;
        net.methanium.veiled.server.lifecycle.ServerShutdown.run(new net.methanium.veiled.server.lifecycle.ServerShutdown.Steps(
            rosterAllocator::close,
            publicLobby::beginShutdown,
            publishedCartography::close,
            panoramaService::close,
            assetSendScheduler::close,
            waitingVoice::close,
            packageExports::terminate,
            shutdown::shutdown,
            recaps::close,
            scenes::evacuateRuntimes,
            publicLobby::finishShutdown,
            locatorPolicy::restore,
            voice::shutdown,
            () -> { server.managedBlock(() -> !mapStorage.busy()); mapStorage.close(); },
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
            }));
    }

    public void onDisconnectEvent(ServerPlayer player) {
        recaps.disconnected(player.getUUID());
        scenes.disconnect(player);
        net.methanium.veiled.server.spatial.VoiceRoutingRegistry.forServer(server).disconnect(player);
        spatialContexts.disconnect(player);
        publicLobby.readyLobby().ifPresent(runtime -> runtime.forget(player));
        UUID id = player.getUUID();
        lobbySetupAccess.disconnected(id);
        itemThrows.discard(id);
        observerCoordinator.disconnected(player);
        connections.onDisconnectEvent(player);
    }

}
