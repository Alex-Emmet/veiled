package net.methanium.veiled.server;

import net.methanium.veiled.Veiled;
import net.methanium.veiled.game.items.item.transaction.ItemCommitFailureException;

import net.methanium.veiled.server.hosting.map.HostedMapService;
import net.methanium.veiled.network.payload.setup.map.SelectionLedgerPayload;

import net.methanium.veiled.server.lifecycle.MatchRuntimeOwner;
import net.methanium.veiled.server.match.MatchPortalOperations;

import net.methanium.veiled.game.mechanics.meeting.HandStateService;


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

import net.methanium.veiled.server.observer.ObserverCoordinator;

import java.util.List;
import java.util.UUID;

import net.methanium.veiled.config.model.WaitingRosterConfigurationEditor;
import net.methanium.veiled.config.persistence.ConfigStore;
import net.methanium.veiled.game.session.state.GameSession;
import net.methanium.veiled.game.session.state.MatchId;
import net.methanium.veiled.game.content.ContentCatalog;
import net.methanium.veiled.game.session.state.GameState;
import net.methanium.veiled.game.content.role.roster.search.RosterAllocator;
import net.methanium.veiled.game.content.role.roster.search.RosterConfigurationValidator;
import net.methanium.veiled.game.content.role.roster.search.RosterPlanner;
import net.methanium.veiled.game.content.role.roster.search.RosterAnalysisService;
import net.methanium.veiled.game.content.role.synergy.RoleSynergyValidator;
import net.methanium.veiled.map.authoring.MapAdministrationService;
import net.methanium.veiled.map.runtime.EditorRuntimeRegistry;
import net.methanium.veiled.map.runtime.MapEditorWorldController;
import net.methanium.veiled.map.persistence.MapRepository;
import net.methanium.veiled.map.persistence.MapSaveRecovery;
import net.methanium.veiled.map.persistence.MapSaveTransactionStore;
import net.methanium.veiled.infrastructure.world.WorldHost;
import net.methanium.veiled.infrastructure.world.template.WorldTemplateStore;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerPlayer;
import net.methanium.veiled.infrastructure.voice.VoicePolicyService;

public final class GameManager {
    private ServerNextTickQueue nextTick;
    MatchRuntimeOwner matchRuntime;
    MatchRuntimeOwner.Access matchAccess;
    private net.methanium.veiled.server.lifecycle.WaitingAccess waitingAccess;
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
    final MatchLocatorPolicy locatorPolicy;
    private final net.methanium.veiled.server.audience.MatchAudienceService observers;
    private final PlayerVisibilityService visibility;
    ObserverCoordinator observerCoordinator;
    private net.methanium.veiled.server.observer.ObserverInteractionServices observerInteractions;
    public net.methanium.veiled.server.observer.ObserverInteractionServices observerInteractions() { return observerInteractions; }
    public ObserverCoordinator observerLifecycle() { return observerCoordinator; }
    PlayerTabPresentationService tabs;

    final HandStateService hands;
    private final net.methanium.veiled.server.item.physical.MatchThrowService itemThrows;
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
    public java.util.concurrent.CompletableFuture<java.nio.file.Path> exportMap(String id) {
        return packageExports.export(id, mapOperations::canReloadMaps);
    }
    private final net.methanium.veiled.server.hosting.lan.ServerLanListingProjection lanListing;
    public net.methanium.veiled.hosting.protocol.lan.LanListing lanListing() { return lanListing.snapshot(); }
    public void publishLanListing() { lanListing.publish(); }
    PrivateMatchObserverPlacement<ServerPlayer> automaticObservers;
    private final java.util.concurrent.atomic.AtomicBoolean stopping;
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
    private final net.methanium.veiled.tutorial.TutorialOrchestrator tutorials;
    private net.methanium.veiled.server.lobby.LobbyReleaseStore lobbyReleases;
    private net.methanium.veiled.server.lobby.LobbyReleaseAdministration lobbyReleaseAdministration;
    public net.methanium.veiled.server.lobby.LobbyReleaseAdministration lobbyReleaseAdministration() { return lobbyReleaseAdministration; }
    private java.nio.file.Path worldConfigPath;
    private final net.methanium.veiled.server.spatial.PlayerSpatialContexts spatialContexts;
    private net.methanium.veiled.server.spatial.PlayerSceneTransitionService scenes;
    public boolean eligibleForNextMatch(UUID player) {
        return !mapAdmin.hasActiveSession(player) && !previews.hasMapPreview(player)
            && !tutorials.blocksAdmission(player);
    }
    public net.methanium.veiled.tutorial.TutorialOrchestrator tutorials() { return tutorials; }
    public net.methanium.veiled.server.spatial.PlayerSpatialContexts spatialContexts() { return spatialContexts; }
    private final net.methanium.veiled.server.spatial.SpatialBoundaryService boundaries;
    public net.methanium.veiled.server.spatial.SpatialBoundaryService boundaries() { return boundaries; }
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
    private final CommandVisibilitySynchronizer commandVisibility;
    private MatchClientLifecyclePublisher lifecycle;
    public MatchClientLifecyclePublisher lifecycle() { return lifecycle; }
    final java.util.concurrent.atomic.AtomicReference<MatchPacketSender> packetSender;
    final MatchPacketSender routedPacketSender;
    static MatchPacketSender packetRouter(java.util.concurrent.atomic.AtomicReference<MatchPacketSender> sender) {
        return (player, payload) -> sender.get().send(player, payload);
    }
    private NextMatchRoleAdministration nextMatchRoles;
    public NextMatchRoleAdministration nextMatchRoles() { return nextMatchRoles; }
    private MapSaveRecovery recovery;
    net.methanium.veiled.map.persistence.MapStorageCoordinator mapStorage;
    net.methanium.veiled.map.persistence.MapDeletionTransactionStore deletionTransactions;
    MapSaveTransactionStore mapSaveTransactions;
    MapRecoveryCoordinator mapRecovery;

    void startHostedAdvertisement() { if (hostedMaps != null) hostedMaps.start(); }
    public boolean installedSources() { return hostedContext != null; }
    public void discoverHostedMapLedger(ServerPlayer actor, SelectionLedgerPayload.Discover request) {
        if (hostedMaps != null) hostedMaps.discover(actor, request);
    }

    public void refreshHostedMapLedger(ServerPlayer actor, SelectionLedgerPayload.Refresh request) {
        if (hostedMaps != null) hostedMaps.refresh(actor, request);
    }

    public void selectHostedMap(ServerPlayer actor, net.methanium.veiled.network.payload.setup.map.SelectHostedMapPayload command) {
        if (hostedMaps != null) hostedMaps.select(actor, command);
    }
    public void cancelHostedMap(ServerPlayer actor,net.methanium.veiled.network.payload.setup.map.HostedMapProgressPayload.Cancel command){if(hostedMaps!=null)hostedMaps.cancel(actor,command);}
    public boolean privateWaitingRestricted(ServerPlayer player) {
        return installedSources() && !roomPresence.active(player.getUUID());
    }
    UUID hostedOwner() { return hostedContext.owner(); }
    boolean stopping() { return stopping.get(); }
    public UUID roomEpoch() { return roomPresence.epoch(); }
    void setupDisconnected(UUID player) { setupApplications.disconnected(player); configuration.disconnected(player); }
    UUID lastReferenceMatchId() { return configuration.lastReferenceMatchId(); }

    void requireEditableSources() {
        if (installedSources()) throw new IllegalStateException("Installed packages cannot be edited or deleted");
        packageExports.requireIdle();
    }

    GameManager(GameManagerComposition.ServerOwners serverOwners,
            GameManagerComposition.MatchOwners matchOwners,
            GameManagerComposition.RoomOwners roomOwners,
            GameManagerComposition.WorldOwners worldOwners) {
        java.util.Objects.requireNonNull(serverOwners);
        java.util.Objects.requireNonNull(matchOwners);
        java.util.Objects.requireNonNull(roomOwners);
        java.util.Objects.requireNonNull(worldOwners);
        if ((serverOwners.hostedContext() == null) != (roomOwners.hostedMaps() == null))
            throw new IllegalArgumentException("Hosted context and map owner must be present together");
        this.server = serverOwners.server();
        this.hostedContext = serverOwners.hostedContext();
        this.stopping = serverOwners.stopping();
        this.packetSender = serverOwners.packetSender();
        this.routedPacketSender = serverOwners.routedPacketSender();
        this.nextTick = serverOwners.nextTick();
        this.diagnostics = serverOwners.diagnostics();
        this.runtimeDiagnostics = serverOwners.runtimeDiagnostics();
        this.supervisor = serverOwners.supervisor();
        this.participantNetwork = serverOwners.participantNetwork();
        this.commandVisibility = serverOwners.commandVisibility();
        this.spatialContexts = serverOwners.spatialContexts();
        this.spatialAssets = serverOwners.spatialAssets();
        this.assetSendScheduler = serverOwners.assetSendScheduler();
        this.matchRuntime = matchOwners.matchRuntime();
        var matches = matchRuntime;
        this.boundaries = new net.methanium.veiled.server.spatial.SpatialBoundaryService(server, spatialContexts,
            new net.methanium.veiled.server.match.MatchBoundaryProjector(server, () -> {
                if (matches.active() != null) return matches.active().session();
                return matches.pending() == null ? null : matches.pending().session();
            }, worldOwners.publicLobby(), matchOwners.observers(), worldOwners.editorRuntimes()));
        this.matchAccess = matchOwners.matchAccess();
        this.startup = matchOwners.startup();
        this.matchPortals = matchOwners.matchPortals();
        this.shutdown = matchOwners.shutdown();
        this.matchActions = matchOwners.matchActions();
        this.locatorPolicy = matchOwners.locatorPolicy();
        this.observers = matchOwners.observers();
        this.visibility = matchOwners.visibility();
        this.observerCoordinator = matchOwners.observerCoordinator();
        this.observerInteractions = matchOwners.observerInteractions();
        this.tabs = matchOwners.tabs();
        this.hands = matchOwners.hands();
        this.itemThrows = matchOwners.itemThrows();
        this.voice = matchOwners.voice();
        this.sessions = matchOwners.sessions();
        this.recaps = matchOwners.recaps();
        this.matchAdministration = matchOwners.matchAdministration();
        this.configuration = roomOwners.configuration();
        this.roomPresence = roomOwners.roomPresence();
        this.waitingVoice = roomOwners.waitingVoice();
        this.publishedCartography = roomOwners.publishedCartography();
        this.setupApplications = roomOwners.setupApplications();
        this.setupAccess = roomOwners.setupAccess();
        this.connections = roomOwners.connections();
        this.previews = roomOwners.previews();
        this.mapOperations = roomOwners.mapOperations();
        this.automaticObservers = roomOwners.automaticObservers();
        this.waitingRoster = roomOwners.waitingRoster();
        this.waitingRosterStore = roomOwners.waitingRosterStore();
        this.configStore = roomOwners.configStore();
        this.hostedMaps = roomOwners.hostedMaps();
        this.content = roomOwners.content();
        this.rosterAllocator = roomOwners.rosterAllocator();
        this.rosterPlanner = roomOwners.rosterPlanner();
        this.rosterConfigurationValidator = roomOwners.rosterConfigurationValidator();
        this.rosterAnalysis = roomOwners.rosterAnalysis();
        this.roleSynergyValidator = roomOwners.roleSynergyValidator();
        this.rosterEditor = roomOwners.rosterEditor();
        this.matchPresets = roomOwners.matchPresets();
        this.lobbySetupAccess = roomOwners.lobbySetupAccess();
        this.lifecycle = roomOwners.lifecycle();
        this.nextMatchRoles = roomOwners.nextMatchRoles();
        this.lobbyCartography = roomOwners.lobbyCartography();
        this.waitingAccess = roomOwners.waitingAccess();
        this.maps = worldOwners.maps();
        this.matchMapSources = worldOwners.matchMapSources();
        this.mapAdmin = worldOwners.mapAdmin();
        this.editorWorlds = worldOwners.editorWorlds();
        this.editorRuntimes = worldOwners.editorRuntimes();
        this.editorAcoustics = worldOwners.editorAcoustics();
        this.worldAccess = worldOwners.worldAccess();
        this.lobbyAccess = worldOwners.lobbyAccess();
        this.worldHost = worldOwners.worldHost();
        this.publicLobby = worldOwners.publicLobby();
        this.lobbyReleases = worldOwners.lobbyReleases();
        this.lobbyReleaseAdministration = worldOwners.lobbyReleaseAdministration();
        this.worldConfigPath = worldOwners.worldConfigPath();
        this.tutorials = worldOwners.tutorials();
        this.scenes = worldOwners.scenes();
        this.templateStore = worldOwners.templateStore();
        this.acousticArtifacts = worldOwners.acousticArtifacts();
        this.panoramas = worldOwners.panoramas();
        this.panoramaService = worldOwners.panoramaService();
        this.packageExports = worldOwners.packageExports();
        this.lanListing = worldOwners.lanListing();
        this.recovery = worldOwners.recovery();
        this.mapStorage = worldOwners.mapStorage();
        this.deletionTransactions = worldOwners.deletionTransactions();
        this.mapSaveTransactions = worldOwners.mapSaveTransactions();
        this.mapRecovery = worldOwners.mapRecovery();
    }




    private final net.methanium.veiled.server.connection.network.ParticipantNetworkRuntime participantNetwork;

    public net.methanium.veiled.server.connection.network.ParticipantNetworkRuntime participantNetwork() {
        return participantNetwork;
    }

    public void tick() {
        supervisor.tick();
        tutorials.tick();
    }

    public net.methanium.veiled.server.audience.MatchAudienceService observers() { return observers; }
    public PlayerVisibilityService visibility() { return visibility; }
    public boolean isActiveMatchLevel(net.minecraft.world.level.Level level) { return matchAccess.activeLevel(level); }

    public HandStateService hands() { return hands; }
    public net.methanium.veiled.server.item.physical.MatchThrowService itemThrows() { return itemThrows; }
    public VoicePolicyService voice() { return voice; }
    public GameState state() { return session() == null ? GameState.WAITING : GameState.PLAYING; }
    public GameSession session() { return matchAccess.session(); }

    public void recordItemCommitFault(GameSession expected, ItemCommitFailureException failure) {
        if (expected == null || session() != expected) return;
        UUID matchId = expected.matchId().value();
        if (matchId.equals(matchRuntime.faultedMatchId())) return;

        matchRuntime.markFaulted(matchId, "Item commit failed");
        Veiled.LOGGER.error("Authoritative item commit failed", failure);
    }

    public boolean matchMutationsAllowed(GameSession active) {
        return healthyMatch(active);
    }
    public boolean healthyMatch(GameSession active) { return matchAccess.healthy(active); }
    public boolean playerInputsAllowed(GameSession active) { return matchAccess.inputsAllowed(active); }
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
    public boolean matchTerminating() { return matchAccess.terminating(); }

    private UpcomingMatchCartography lobbyCartography;
    private SpatialAssetRequests spatialAssets;
    public SpatialAssetRequests spatialAssets() { return spatialAssets; }

    public boolean isWaitingOperational() { return waitingAccess.waiting(); }



    public MapRepository maps() { return maps; }
    public MapAdministrationService mapAdmin() { return mapAdmin; }
    public MapOperationsCoordinator mapOperations() { return mapOperations; }




    GameSession requireSession() { return matchAccess.requireSession(); }

    void requireWaiting() { waitingAccess.require(); }
    void requireWaitingState() { waitingAccess.requireState(); }

    void runNextTickTasks() { nextTick.runScheduled(server); }


    public void shutdown() {
        lanListing.clear();
        stopping.set(true);
        participantNetwork.clear();
        net.methanium.veiled.server.lifecycle.ServerShutdown.run(new net.methanium.veiled.server.lifecycle.ServerShutdown.Steps(
            rosterAllocator::close,
            () -> {
                scenes.stopTransfers();
                tutorials.beginShutdown();
                publicLobby.beginShutdown();
            },
            publishedCartography::close,
            panoramaService::close,
            assetSendScheduler::close,
            waitingVoice::close,
            packageExports::terminate,
            shutdown::shutdown,
            recaps::close,
            scenes::evacuateRuntimes,
            tutorials::drain,
            connections::closeRosterStorage,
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

    public void declineAutomaticObservation(ServerPlayer player) { automaticObservers.decline(player); }

    public void playerReplaced(ServerPlayer previous, ServerPlayer replacement, boolean initialize) {
        if (hostedMaps != null) hostedMaps.retireSelectionScope(previous);
        tutorials.disconnect(previous);
        automaticObservers.replaced(previous, replacement);
        scenes.disconnect(previous);
        publicLobby.readyLobby().ifPresent(runtime -> runtime.forget(previous));
        previews.forget(previous);
        net.methanium.veiled.server.spatial.VoiceRoutingRegistry.forServer(server).disconnect(previous);
        boundaries.disconnect(previous);
        spatialContexts.replacePlayer(previous, replacement);
        if (initialize) connections.queuePlayerInitialization(replacement);
    }

    public void onDisconnectEvent(ServerPlayer player) {
        if (hostedMaps != null) hostedMaps.retireSelectionScope(player);
        tutorials.disconnect(player);
        automaticObservers.disconnected(player);
        recaps.disconnected(player.getUUID());
        scenes.disconnect(player);
        net.methanium.veiled.server.spatial.VoiceRoutingRegistry.forServer(server).disconnect(player);
        boundaries.disconnect(player);
        spatialContexts.disconnect(player);
        publicLobby.readyLobby().ifPresent(runtime -> runtime.forget(player));
        UUID id = player.getUUID();
        lobbySetupAccess.disconnected(id);
        itemThrows.discard(id);
        observerCoordinator.disconnected(player);
        connections.onDisconnectEvent(player);
    }

}
