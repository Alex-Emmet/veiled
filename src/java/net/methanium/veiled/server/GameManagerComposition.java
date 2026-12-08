package net.methanium.veiled.server;
import net.methanium.veiled.server.spatial.PublishedCartographyService;
import net.methanium.veiled.server.hosting.map.HostedMapService;
import net.methanium.veiled.server.assembly.AssemblyRollback;
import net.methanium.veiled.server.lifecycle.MatchRuntimeOwner;
import net.methanium.veiled.server.match.MatchPortalOperations;
import net.methanium.veiled.game.mechanics.meeting.HandStateService;
import net.methanium.veiled.server.item.physical.*;
import net.methanium.veiled.game.content.*;
import net.methanium.veiled.server.diagnostic.*;
import net.methanium.veiled.server.admin.*;
import net.methanium.veiled.server.connection.*;
import net.methanium.veiled.server.match.*;
import net.methanium.veiled.server.runtime.*;
import net.methanium.veiled.server.setup.*;
import net.methanium.veiled.server.observer.ObserverCoordinator;
import java.util.Map;
import java.util.UUID;
import net.methanium.veiled.config.model.WaitingRosterConfigurationEditor;
import net.methanium.veiled.debug.MatchAuditStore;
import net.methanium.veiled.game.content.ContentCatalog;
import net.methanium.veiled.game.content.role.roster.search.RosterAllocator;
import net.methanium.veiled.game.content.role.roster.search.RosterConfigurationValidator;
import net.methanium.veiled.game.content.role.roster.search.RosterPlanner;
import net.methanium.veiled.game.content.role.roster.search.RosterAnalysisService;
import net.methanium.veiled.game.content.role.synergy.RoleSynergyValidator;
import net.methanium.veiled.server.match.MinecraftPresentation;
import net.methanium.veiled.map.runtime.EditorRuntimeRegistry;
import net.methanium.veiled.map.persistence.MapRepository;
import net.methanium.veiled.map.persistence.MapRevisionCommitter;
import net.methanium.veiled.map.persistence.MapSaveRecovery;
import net.methanium.veiled.map.persistence.MapSaveTransactionStore;
import net.methanium.veiled.infrastructure.world.preparation.MinecraftWorldHost;
import net.methanium.veiled.infrastructure.world.WorldHost;
import net.methanium.veiled.infrastructure.world.template.WorldTemplateStore;
import net.methanium.veiled.infrastructure.voice.VoicePolicyService;
import net.methanium.veiled.game.session.state.*;
import net.methanium.veiled.server.presentation.ShaderAtmosphereService;
import net.methanium.veiled.server.presentation.*;
import net.methanium.veiled.map.authoring.MapAdministrationService;
import net.methanium.veiled.map.runtime.MapEditorWorldController;
import net.methanium.veiled.server.audience.MatchAudienceService;
import net.methanium.veiled.server.observer.*;
import net.methanium.veiled.server.spatial.PlayerSceneTransitionService;
import net.methanium.veiled.server.lobby.LobbyAdministrationService;
import net.methanium.veiled.server.lobby.LobbyAvailability;
import net.methanium.veiled.server.lobby.LobbyStatusProjector;
import net.methanium.veiled.server.lobby.PublicLobbyCoordinator;
import net.methanium.veiled.network.view.setup.room.LobbyStatusView;
import net.methanium.veiled.tutorial.TutorialOrchestrator;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerPlayer;

public final class GameManagerComposition {
    record ServerOwners(
            MinecraftServer server,
            net.methanium.veiled.server.hosting.HostedServerContext hostedContext,
            java.util.concurrent.atomic.AtomicBoolean stopping,
            java.util.concurrent.atomic.AtomicReference<MatchPacketSender> packetSender,
            MatchPacketSender routedPacketSender,
            ServerNextTickQueue nextTick,
            net.methanium.veiled.server.connection.network.ParticipantNetworkRuntime participantNetwork,
            ServerDiagnostics diagnostics,
            RuntimeDiagnostics runtimeDiagnostics,
            net.methanium.veiled.server.lifecycle.ServerOperationalSupervisor supervisor,
            CommandVisibilitySynchronizer commandVisibility,
            net.methanium.veiled.server.spatial.PlayerSpatialContexts spatialContexts,
            SpatialAssetRequests spatialAssets,
            AssetSendScheduler assetSendScheduler,
            ShaderAtmosphereService atmosphere) {
        ServerOwners {
            java.util.Objects.requireNonNull(server);
            java.util.Objects.requireNonNull(stopping);
            java.util.Objects.requireNonNull(packetSender);
            java.util.Objects.requireNonNull(routedPacketSender);
            java.util.Objects.requireNonNull(nextTick);
            java.util.Objects.requireNonNull(runtimeDiagnostics);
            java.util.Objects.requireNonNull(supervisor);
            java.util.Objects.requireNonNull(commandVisibility);
            java.util.Objects.requireNonNull(spatialContexts);
            java.util.Objects.requireNonNull(spatialAssets);
            java.util.Objects.requireNonNull(assetSendScheduler);
            java.util.Objects.requireNonNull(atmosphere);
        }
    }
    record MatchOwners(
            MatchRuntimeOwner matchRuntime,
            MatchRuntimeOwner.Access matchAccess,
            MatchStartupCoordinator startup,
            MatchPortalOperations matchPortals,
            MatchShutdownCoordinator shutdown,
            MatchActionAdmission matchActions,
            MatchLocatorPolicy locatorPolicy,
            net.methanium.veiled.server.audience.MatchAudienceService observers,
            PlayerVisibilityService visibility,
            ObserverCoordinator observerCoordinator,
            net.methanium.veiled.server.observer.ObserverInteractionServices observerInteractions,
            PlayerTabPresentationService tabs,
            HandStateService hands,
            net.methanium.veiled.server.item.physical.MatchThrowService itemThrows,
            VoicePolicyService voice,
            GameSessionFactory sessions,
            net.methanium.veiled.server.recap.ServerRecapDelivery recaps,
            MatchAdministrationServices matchAdministration) {
        MatchOwners {
            java.util.Objects.requireNonNull(matchRuntime);
            java.util.Objects.requireNonNull(matchAccess);
            java.util.Objects.requireNonNull(startup);
            java.util.Objects.requireNonNull(matchPortals);
            java.util.Objects.requireNonNull(shutdown);
            java.util.Objects.requireNonNull(matchActions);
            java.util.Objects.requireNonNull(locatorPolicy);
            java.util.Objects.requireNonNull(observers);
            java.util.Objects.requireNonNull(visibility);
            java.util.Objects.requireNonNull(observerCoordinator);
            java.util.Objects.requireNonNull(observerInteractions);
            java.util.Objects.requireNonNull(tabs);
            java.util.Objects.requireNonNull(hands);
            java.util.Objects.requireNonNull(itemThrows);
            java.util.Objects.requireNonNull(voice);
            java.util.Objects.requireNonNull(sessions);
            java.util.Objects.requireNonNull(recaps);
            java.util.Objects.requireNonNull(matchAdministration);
        }
    }
    record RoomOwners(
            WaitingConfigurationCoordinator configuration,
            WaitingRoomCoordinator roomPresence,
            WaitingVoiceService waitingVoice,
            PublishedCartographyService publishedCartography,
            SetupApplicationService setupApplications,
            SetupAvailabilityService setupAccess,
            PlayerConnectionCoordinator connections,
            MapPreviewCoordinator previews,
            MapOperationsCoordinator mapOperations,
            PrivateMatchObserverPlacement<ServerPlayer> automaticObservers,
            WaitingRoster waitingRoster,
            WaitingRosterStore waitingRosterStore,
            HostedMapService hostedMaps,
            ContentCatalog content,
            RosterAllocator rosterAllocator,
            RosterPlanner rosterPlanner,
            RosterConfigurationValidator rosterConfigurationValidator,
            RosterAnalysisService rosterAnalysis,
            RoleSynergyValidator roleSynergyValidator,
            WaitingRosterConfigurationEditor rosterEditor,
            net.methanium.veiled.config.presets.MatchPresetRepository matchPresets,
            LobbySetupAccessPublisher lobbySetupAccess,
            MatchClientLifecyclePublisher lifecycle,
            NextMatchRoleAdministration nextMatchRoles,
            UpcomingMatchCartography lobbyCartography,
            net.methanium.veiled.server.lifecycle.WaitingAccess waitingAccess) {
        RoomOwners {
            java.util.Objects.requireNonNull(configuration);
            java.util.Objects.requireNonNull(roomPresence);
            java.util.Objects.requireNonNull(waitingVoice);
            java.util.Objects.requireNonNull(publishedCartography);
            java.util.Objects.requireNonNull(setupApplications);
            java.util.Objects.requireNonNull(setupAccess);
            java.util.Objects.requireNonNull(connections);
            java.util.Objects.requireNonNull(previews);
            java.util.Objects.requireNonNull(mapOperations);
            java.util.Objects.requireNonNull(automaticObservers);
            java.util.Objects.requireNonNull(waitingRoster);
            java.util.Objects.requireNonNull(waitingRosterStore);
            java.util.Objects.requireNonNull(content);
            java.util.Objects.requireNonNull(rosterAllocator);
            java.util.Objects.requireNonNull(rosterPlanner);
            java.util.Objects.requireNonNull(rosterConfigurationValidator);
            java.util.Objects.requireNonNull(rosterAnalysis);
            java.util.Objects.requireNonNull(roleSynergyValidator);
            java.util.Objects.requireNonNull(rosterEditor);
            java.util.Objects.requireNonNull(matchPresets);
            java.util.Objects.requireNonNull(lobbySetupAccess);
            java.util.Objects.requireNonNull(lifecycle);
            java.util.Objects.requireNonNull(nextMatchRoles);
            java.util.Objects.requireNonNull(lobbyCartography);
            java.util.Objects.requireNonNull(waitingAccess);
        }
    }
    record WorldOwners(
            MapRepository maps,
            MatchMapSourceAccess matchMapSources,
            MapAdministrationService mapAdmin,
            MapEditorWorldController editorWorlds,
            EditorRuntimeRegistry editorRuntimes,
            EditorAcousticOperations editorAcoustics,
            PlayerWorldAccess worldAccess,
            LobbyRuntimeAccess lobbyAccess,
            WorldHost worldHost,
            net.methanium.veiled.server.lobby.PublicLobbyCoordinator publicLobby,
            net.methanium.veiled.tutorial.TutorialOrchestrator tutorials,
            net.methanium.veiled.server.lobby.LobbyReleaseStore lobbyReleases,
            net.methanium.veiled.server.lobby.LobbyReleaseAdministration lobbyReleaseAdministration,
            java.nio.file.Path worldConfigPath,
            net.methanium.veiled.server.spatial.PlayerSceneTransitionService scenes,
            WorldTemplateStore templateStore,
            net.methanium.veiled.infrastructure.acoustic.storage.AcousticArtifactStore acousticArtifacts,
            net.methanium.veiled.map.persistence.PanoramaStore panoramas,
            PanoramaService panoramaService,
            MapPackageExportService packageExports,
            net.methanium.veiled.server.hosting.lan.ServerLanListingProjection lanListing,
            MapSaveRecovery recovery,
            net.methanium.veiled.map.persistence.MapStorageCoordinator mapStorage,
            net.methanium.veiled.map.persistence.MapDeletionTransactionStore deletionTransactions,
            MapSaveTransactionStore mapSaveTransactions,
            MapRecoveryCoordinator mapRecovery) {
        WorldOwners {
            java.util.Objects.requireNonNull(maps);
            java.util.Objects.requireNonNull(matchMapSources);
            java.util.Objects.requireNonNull(mapAdmin);
            java.util.Objects.requireNonNull(editorWorlds);
            java.util.Objects.requireNonNull(editorRuntimes);
            java.util.Objects.requireNonNull(editorAcoustics);
            java.util.Objects.requireNonNull(worldAccess);
            java.util.Objects.requireNonNull(lobbyAccess);
            java.util.Objects.requireNonNull(worldHost);
            java.util.Objects.requireNonNull(publicLobby);
            java.util.Objects.requireNonNull(tutorials);
            java.util.Objects.requireNonNull(lobbyReleases);
            java.util.Objects.requireNonNull(lobbyReleaseAdministration);
            java.util.Objects.requireNonNull(worldConfigPath);
            java.util.Objects.requireNonNull(scenes);
            java.util.Objects.requireNonNull(templateStore);
            java.util.Objects.requireNonNull(acousticArtifacts);
            java.util.Objects.requireNonNull(panoramas);
            java.util.Objects.requireNonNull(panoramaService);
            java.util.Objects.requireNonNull(packageExports);
            java.util.Objects.requireNonNull(lanListing);
            java.util.Objects.requireNonNull(recovery);
            java.util.Objects.requireNonNull(mapStorage);
            java.util.Objects.requireNonNull(deletionTransactions);
            java.util.Objects.requireNonNull(mapSaveTransactions);
            java.util.Objects.requireNonNull(mapRecovery);
        }
    }
    private GameManagerComposition() {}
    public static GameManager create(MinecraftServer server, net.methanium.veiled.server.hosting.HostedServerContext context,
            AssemblyRollback rollback, net.methanium.veiled.server.assembly.ContentServices contentServices,
            net.methanium.veiled.server.assembly.StorageServices storageServices,
            net.methanium.veiled.map.persistence.MapStorageCoordinator mapStorage, HostedMapService hostedMaps,
            net.methanium.veiled.server.assembly.WorldServices world,
            net.methanium.veiled.server.assembly.EditorServices editor, MatchRuntimeOwner runtime,
            ServerNextTickQueue nextTick) {
        var locatorPolicy = new MatchLocatorPolicy();
        var observers = new net.methanium.veiled.server.audience.MatchAudienceService();
        var visibility = new PlayerVisibilityService(observers);
        var hands = new HandStateService();
        var itemThrows = new net.methanium.veiled.server.item.physical.MatchThrowService();
        var stopping = new java.util.concurrent.atomic.AtomicBoolean();
        var spatialContexts = new net.methanium.veiled.server.spatial.PlayerSpatialContexts();
        var commandVisibility = new CommandVisibilitySynchronizer();
        var packetSender = new java.util.concurrent.atomic.AtomicReference<MatchPacketSender>(
            net.fabricmc.fabric.api.networking.v1.ServerPlayNetworking::send);
        var routedPacketSender = GameManager.packetRouter(packetSender);

        java.util.Objects.requireNonNull(server);
        var hostedContext = context;
        var matchRuntime = java.util.Objects.requireNonNull(runtime);
        var atmosphere = new ShaderAtmosphereService(server, net.fabricmc.loader.api.FabricLoader.getInstance()
            .getConfigDir().resolve("veiled/shader-atmosphere.properties"));
        rollback.own("atmosphere", () -> atmosphere.close().isDone());
        var assetSendScheduler = new AssetSendScheduler(server);
        rollback.own("asset sends", () -> { assetSendScheduler.close(); return true; });
        var shutdown = new MatchShutdownCoordinator();
        var shutdownOwner = shutdown;
        var ownedRuntime = matchRuntime;
        var matchAccess = new MatchRuntimeOwner.Access(matchRuntime, shutdown::terminationRequested,
            () -> shutdownOwner.pendingFailedStartCleanup != null);
        var matchOwner = matchAccess;
        var stopState = stopping;
        var throwOwner = itemThrows;
        var commandOwner = commandVisibility;
        var matchActions = new MatchActionAdmission(matchAccess::session, shutdown::terminationRequested,
            matchAccess::healthy, matchAccess::inputsAllowed);
        var roomPresence = new WaitingRoomCoordinator();
        var connections = new PlayerConnectionCoordinator(server, hands);

        var tabs = new PlayerTabPresentationService(server, matchAccess::session, observers, roomPresence::epoch, matchRuntime::active);

        var waitingAccess = new net.methanium.veiled.server.lifecycle.WaitingAccess(matchRuntime, matchAccess, stopping::get,
            () -> shutdownOwner.failedStartCleanupStatus().orElseThrow().runtimeId());
        var configuration = new WaitingConfigurationCoordinator(storageServices.waitingStore(), waitingAccess::require,
            waitingAccess::requireState, server, hostedMaps);
        var waitingConfiguration = configuration;
        waitingAccess.bindSaving(() -> waitingConfiguration.blocked() || hostedMaps != null && hostedMaps.blocked(),
            waitingConfiguration::uncertain);
        var waitingOwner = waitingAccess;
        rollback.own("waiting configuration", () -> { waitingConfiguration.closeStorage(); return true; });

        var matchPortals = new MatchPortalOperations(ownedRuntime::active, matchAccess::inputsAllowed, observers::observing);
        var lifecycle = new MatchClientLifecyclePublisher(server, routedPacketSender,
            configuration::retainResultReference);
        var matchAdministration = new MatchAdministrationServices(server, matchAccess::session, matchAccess::requireSession,
            matchAccess::healthy, matchAccess::terminating, () -> { if (!server.isSameThread()) throw new IllegalStateException("Administrative mutations require server thread"); }, itemThrows,
            player -> matchOwner.activeLevel(player.level()));
        var recaps = rollback.acquireStorage("recaps",
            () -> new net.methanium.veiled.server.recap.ServerRecapDelivery(server, roomPresence::epoch,
                matchAccess::session, matchAccess::terminating, observers, assetSendScheduler, routedPacketSender),
            net.methanium.veiled.server.recap.ServerRecapDelivery::drain);
        var diagnostics = ServerRuntime.diagnostics(server);
        var waitingRosterStore = storageServices.rosterStore();
        var waitingRoster = storageServices.roster();
        var rosterFiles = storageServices.rosterFiles();
        var knownPlayers = new net.methanium.veiled.server.setup.KnownPlayerDirectory(
            rosterFiles.names(), rosterFiles.identities());
        var rosterPersistence = new net.methanium.veiled.server.setup.LobbyRosterPersistence(server, rosterFiles,
            document -> waitingRoster.replacePreferences(document.preferences()));
        connections.bindRosterStorage(rosterPersistence, knownPlayers);
        rollback.own("roster storage", connections.rosterShutdown()::poll);
        MinecraftPresentation.clearStaleMatchTeam(server);
        var content = contentServices.content();
        var rosterEditor = contentServices.editor();
        var rosterPlanner = contentServices.planner();
        var rosterAllocator = contentServices.allocator();
        var rosterAnalysis = contentServices.analysis();
        var rosterConfigurationValidator = contentServices.validator();
        var roleSynergyValidator = contentServices.synergy();
        var nextMatchRoles = new NextMatchRoleAdministration(server, content, rosterPlanner,
            configuration, connections, () -> ownedRuntime.pending() != null, matchAccess::session);
        var paths = storageServices.paths();
        var matchPresets = new net.methanium.veiled.config.presets.MatchPresetRepository(paths.configDir().resolve("veiled/match-presets.json"));
        var panoramas = new net.methanium.veiled.map.persistence.PanoramaStore(
            (paths.storageRoot() == null ? paths.gameDir() : paths.storageRoot()).resolve("media/panoramas"));
        var maps = storageServices.maps();
        var matchMapSources = new MatchMapSourceAccess(maps, context != null,
            () -> hostedMaps == null ? null : hostedMaps.source(),
            () -> hostedMaps == null ? null : hostedMaps.snapshot().selection(),
            world::host, storageServices.stores()::templates, world::recovery);
        var worldConfigPath = paths.worldConfigPath();
        var stores = storageServices.stores();
        var templateStore = stores.templates();
        var acousticArtifacts = stores.acoustics();
        var mapSaveTransactions = stores.saves();
        var packageExports = rollback.acquireStorage("package exports",
            () -> new MapPackageExportService(server, maps, paths.mapsDir(), paths.worldRoot(), panoramas,
                mapSaveTransactions, () -> context != null, stopping::get), MapPackageExportService::terminate);
        var deletionTransactions = storageServices.deletions();
        net.methanium.veiled.Veiled.LOGGER.info(
            "Map discovery: published={}, drafts={}, legacy={}, problems={}",
            maps.all().size(), maps.validDraftCount(), maps.legacyMaps().size(), maps.loadProblems().size());
        var worldHost = world.host();
        var lobbyReleases = world.lobbyReleases();
        var recovery = world.recovery();
        var mapRecovery = world.mapRecovery();
        var publicLobby = world.publicLobby();
        var scenes = new net.methanium.veiled.server.spatial.PlayerSceneTransitionService(server, publicLobby, spatialContexts,
            context == null ? null : connections::prepareWaitingPlayer);
        ((MinecraftWorldHost) worldHost).configureScenes(scenes);
        var voice = new VoicePolicyService(server, observers);
        var sessions = new GameSessionFactory(server, hands, worldHost::enterLobby, context == null ? MatchAuditStore.defaultStore()
            : new MatchAuditStore(context.storage().auditLogs()), voice, content);
        var editorRuntimes = editor.runtimes();
        var mapEditor = editor.editor();
        var exportOwner = packageExports;
        var mapAdmin = new MapAdministrationService(mapEditor,
            () -> context == null && !exportOwner.inProgress() && waitingOwner.waiting());
        var editorWorlds = new MapEditorWorldController(server, nextTick, mapAdmin, maps, worldHost,
             new MapRevisionCommitter(worldHost, acousticArtifacts, mapSaveTransactions, mapStorage,
                ServerThreadExecutor.duringShutdown(server), mapRecovery,
                net.methanium.veiled.map.publication.PublicationFaultInjector.NONE), editorRuntimes, panoramas,
            worldHost.preparationLimits().maxEditorWorkspaces(), new net.methanium.veiled.map.persistence.MapCreationAdmission(
                mapStorage, mapSaveTransactions, templateStore, acousticArtifacts));
        var previews = new MapPreviewCoordinator(new MapPreviewCoordinator.Inputs(server, waitingAccess::require, context != null,
            mapAdmin, editorWorlds, maps, worldHost, lobbyReleases, scenes));
        Runnable editableGuard = () -> {
            if (context != null) throw new IllegalStateException("Installed packages cannot be edited or deleted");
            exportOwner.requireIdle();
        };
        var mapOperations = new MapOperationsCoordinator(new MapOperationsPorts.Ports(
            new MapOperationsPorts.StorageOwners(maps, mapStorage, deletionTransactions, mapSaveTransactions,
                templateStore, acousticArtifacts, mapRecovery, worldHost),
            new MapOperationsPorts.EditingOwners(mapAdmin, editorWorlds, previews),
            new MapOperationsPorts.RoomContext(server, configuration, context != null, waitingAccess::waiting,
                shutdown::hasPendingCleanup, waitingAccess::require, editableGuard)));
        var lobbyAccess = new LobbyRuntimeAccess(publicLobby, previews);
        var mapAdminOwner = mapAdmin;
        var previewOwner = previews;
        var roomOwner = roomPresence;
        var audienceOwner = observers;
        var activeMatch = matchAccess;
        var worldAccess = new PlayerWorldAccess(editorRuntimes, mapAdmin, lobbyAccess, observers, connections,
            player -> context != null && !roomOwner.active(player.getUUID()), activeMatch::activeLevel,
            player -> activeMatch.activeLevel(player.level()) && audienceOwner.adminObserver(player.getUUID())
                && VeiledPermissions.canAdminister(player.createCommandSourceStack()));
        var observerCoordinator = ObserverAssembly.create(server, observers, visibility, tabs, matchAccess::requireSession,
            ownedRuntime::active, mapAdmin, editorWorlds, previews, scenes, roomPresence, connections,
            voice::publishModeration, ObserverAssembly.voiceRefresh(server, matchRuntime, observers));
        var automaticObservers = new PrivateMatchObserverPlacement<>(new PrivateMatchObserverAdapter(server, matchRuntime,
            matchAccess, stopping::get, context != null, observerCoordinator, observers, mapAdmin, editorWorlds, previews, roomPresence));
        var waitingVoice = new WaitingVoiceService(server, context != null, roomPresence, player -> {
            var pending = ownedRuntime.pending();
            return pending != null && pending.participants().contains(player);
        }, observerCoordinator::pendingEvacuation);
        java.util.function.Predicate<UUID> availableForParticipation = player ->
            !mapAdminOwner.hasActiveSession(player) && !previewOwner.hasMapPreview(player);
        var tutorialRoot = paths.storageRoot() == null ? worldConfigPath.getParent() : paths.storageRoot();
        var tutorials = new net.methanium.veiled.tutorial.TutorialOrchestrator(server, worldHost, publicLobby,
            spatialContexts, tutorialRoot.resolve("tutorial-progress"), player -> {
                var session = matchAccess.session();
                var pending = matchRuntime.pending();
                return !stopping.get() && availableForParticipation.test(player)
                    && (session == null || session.findPlayer(player) == null)
                    && (pending == null || !pending.participants().contains(player));
            }, () -> {
                configuration.markRoleSetupDirty();
                roomPresence.invalidateProjection();
            });
        java.util.function.Predicate<UUID> eligibleForNextMatch = player ->
            availableForParticipation.test(player) && !tutorials.blocksAdmission(player);
        var startup = new MatchStartupCoordinator(new MatchStartupCoordinator.Runtime(server, worldHost, matchRuntime,
            matchMapSources, sessions, locatorPolicy, roomPresence, waitingVoice, scenes,
            waitingAccess::require, eligibleForNextMatch, shutdown,
            new net.methanium.veiled.server.match.MatchActivationPublication.Output(configuration::markBookReferenceDirty,
                nextMatchRoles::consume, automaticObservers::activated, atmosphere::prepare, atmosphere::publish)));
        var observerInteractions = new net.methanium.veiled.server.observer.ObserverInteractionServices(server, roomPresence::epoch, matchAccess::session,
            observers, matchAccess::activeLevel, observerCoordinator::pendingEvacuation, shutdown::terminationRequested);
        var portalsOwner = matchPortals;
        var editorAcoustics = new EditorAcousticOperations(editorRuntimes, mapAdmin, worldHost,
            worldAccess::canModifyEditorWorld, ownedRuntime::active, connections::knownPlayerName,
            (player, pos) -> portalsOwner.mayUseMatchPortal(player, player.level(), pos));
        var lobbyReleaseAdministration = new net.methanium.veiled.server.lobby.LobbyReleaseAdministration(
            waitingAccess::require, maps, mapAdmin, mapStorage, mapSaveTransactions,
            lobbyReleases, worldHost, worldConfigPath, server, roomPresence::invalidateProjection);
        var setupApplications = new SetupApplicationService(
            new SetupApplicationService.Room(server, roomPresence::epoch, waitingAccess::waiting,
                context != null, roomPresence, connections, startup),
            new SetupApplicationService.Configuration(configuration, matchMapSources, mapAdmin),
            new SetupApplicationService.Roster(content, rosterEditor, matchPresets));
        var setupAccess = new SetupAvailabilityService(server, waitingAccess::waiting, () -> matchOwner.session() != null,
            () -> ownedRuntime.pending() != null, () -> shutdownOwner.pendingFailedStartCleanup != null,
            publicLobby, scenes, context != null, mapAdmin, editorWorlds, previews, shutdown, configuration, matchMapSources,
            connections, nextMatchRoles, startup, roomPresence, routedPacketSender);
        var publishedCartography = new PublishedCartographyService(new PublishedCartographyService.Inputs(server, context != null,
            matchMapSources::matchMaps, matchMapSources::matchMap, configuration::waitingConfigRevision,
            () -> waitingConfiguration.waitingConfig().mapId(), setupAccess::canOpenLobbySetup,
            () -> hostedMaps == null ? null : hostedMaps.snapshot().selection(),
            () -> hostedMaps == null ? null : hostedMaps.source(), roomPresence::epoch,
            routedPacketSender, assetSendScheduler));
        var cartographyOwner = publishedCartography;
        rollback.own("cartography", () -> { cartographyOwner.close(); return true; });
        var matchSourcesOwner = matchMapSources;
        var lobbyCartography = new UpcomingMatchCartography(server, () -> {
            var map = waitingConfiguration.waitingConfig().mapId();
            return map == null ? null : matchSourcesOwner.matchMap(map);
        }, matchSourcesOwner::retainMatchSource, mapAdmin::hasActiveSession, matchAccess::activeLevel, assetSendScheduler);
        var lobbySetupAccess = new LobbySetupAccessPublisher(server, roomPresence::publish,
            setupAccess::canOpenLobbySetup, worldAccess::inventoryRestricted, routedPacketSender);
        var spatialAssets = new SpatialAssetRequests(spatialContexts, previews, publicLobby, matchAccess::session, lobbyCartography);
        var publicLobbyOwner = publicLobby;
        var lanListing = new net.methanium.veiled.server.hosting.lan.ServerLanListingProjection(server, context,
            roomPresence::epoch, publicLobbyOwner::availability, () -> ownedRuntime.pending() == null
                    && (matchOwner.session() == null || matchOwner.healthy(matchOwner.session())),
            stopState::get, () -> matchOwner.session() != null);
        var panoramaService = rollback.acquireStorage("panoramas",
            () -> new PanoramaService(server, routedPacketSender, hostedMaps, roomPresence::epoch, assetSendScheduler,
                mapEditor, panoramas, paths.panoramaUploadDir()), PanoramaService::beginShutdown);
        var editorOwner = editorWorlds;
        var connectionOwner = connections;
        var supervisorStatus = new net.methanium.veiled.server.lifecycle.ServerOperationalSupervisor.Status();
        var reconciler = new net.methanium.veiled.server.lifecycle.ClientStateReconciler(matchAccess::lifecycle, lifecycle, diagnostics,
            supervisorStatus,
            configuration::bookReferencePublicationDue, configuration::publishBookReference,
            configuration::publishPendingConfiguration);
        var matchTicks = new net.methanium.veiled.server.match.MatchTickCoordinator(server, matchRuntime,
            shutdown::terminationRequested, MatchShutdownCoordinator::summarizeFailure, diagnostics,
            roomPresence::epoch, spatialContexts, observerCoordinator);
        var runtimeDiagnostics = new RuntimeDiagnostics(worldHost, editorWorlds, previews, recovery, startup, shutdown,
            matchAccess::session, matchAccess::lifecycle, waitingAccess::waiting, nextTick::size,
            () -> new RuntimeDiagnostics.OperationalStatus(supervisorStatus.failures(), supervisorStatus.lastFailure(),
                ownedRuntime.faultedMatchId(), ownedRuntime.faultedReason()));
        var diagnosticsOwner = runtimeDiagnostics;
        var configurationOwner = configuration;
        var observerOwner = observerCoordinator;
        var automaticObserverOwner = automaticObservers;
        var participantNetwork = new net.methanium.veiled.server.connection.network.ParticipantNetworkRuntime();
        var supervisor = new net.methanium.veiled.server.lifecycle.ServerOperationalSupervisor(server, diagnostics, supervisorStatus,
            new net.methanium.veiled.server.lifecycle.ServerOperationalSupervisor.Operations(
                new net.methanium.veiled.server.lifecycle.ServerOperationalSupervisor.RoomOperations(
                    roomPresence::enforceWaiting, waitingVoice::refresh, tick -> throwOwner.cleanup(matchOwner.session(), tick),
                    lobbyCartography::tick, () -> worldHost.tick(mapAdminOwner::advanceWorldValidation), publicLobby::tick, scenes::tick, tick -> {
                        mapAdminOwner.tickWorldBrush();
                        editorOwner.tick();
                    }, () -> {
                        previewOwner.finishPendingPreviews();
                        connectionOwner.processPendingHandCleanup();
                        previewOwner.releaseEmptyDeferredPreviews();
                        editorOwner.releaseEmptyDeferredCleanup();
                    }, connections::processPendingConnections,
                    () -> { observerOwner.tick(); automaticObserverOwner.tick(server.getTickCount()); },
                    lobbySetupAccess::publish, publishedCartography::tick, connections::enforceInventories, tick -> {
                        if (tick % 200 == 0) diagnosticsOwner.verifyWaitingOwnership("waiting");
                        configurationOwner.flushRoleSetupChanges();
                    }, () -> commandOwner.synchronize(server)),
                new net.methanium.veiled.server.lifecycle.ServerOperationalSupervisor.MatchOperations(
                    startup::finishPendingMatchStart, matchAccess::session, matchTicks::tick,
                    matchAdministration::hasPauseGuard, matchAdministration::enforcePause, matchAdministration::clearPauseGuard,
                    shutdown::terminationRequested, matchTicks::portals,
                    active -> MapBoundaryController.enforce(server, active, ownedRuntime.active().runtimeMap()),
                    matchTicks::acoustics, () -> commandOwner.synchronize(server))),
            new net.methanium.veiled.server.lifecycle.ServerOperationalSupervisor.Recovery(
                new net.methanium.veiled.server.lifecycle.ServerOperationalSupervisor.PersistenceRecovery(
                    configuration::tickPersistence, hostedMaps == null ? null : hostedMaps::tickPersistence,
                    () -> net.methanium.veiled.server.photography.PhotoStorageLease.drainCompletions(matchOwner.session()), recaps::tick,
                    reconciler::tick, () -> participantNetwork.tick(server, matchOwner.session()),
                    panoramaService::tick, assetSendScheduler::tick,
                    hostedMaps == null ? null : hostedMaps::publishProgress),
                new net.methanium.veiled.server.lifecycle.ServerOperationalSupervisor.MatchRecovery(
                    matchTicks::advanceTerminal, shutdown::tickTermination, shutdown::retryFailedStartCleanup,
                    shutdown::retryDetachedCleanups)));
        configuration.bind(new WaitingConfigurationCoordinator.Content(content, rosterEditor, maps, worldHost, worldHost::hasCompiledAcoustics,
                matchPresets, matchMapSources),
            new WaitingConfigurationCoordinator.Room(server, waitingAccess::require, waitingAccess::requireState,
                waitingAccess::waiting, matchAccess::session, context != null, roomPresence, connections, nextMatchRoles, setupAccess,
                startup, mapAdmin, mapStorage, routedPacketSender));
        configuration.initializeWaitingConfig(storageServices.dedicatedWaiting());
        startup.bind(MatchStartupPorts.assemble(configuration, mapStorage, hostedMaps, connections, nextMatchRoles,
            rosterAllocator, content, roleSynergyValidator, previews, mapAdmin, editorWorlds, runtimeDiagnostics, lifecycle));
        shutdown.bind(MatchShutdownPorts.assemble(matchRuntime, server, startup, observerCoordinator, locatorPolicy,
            worldHost, editorWorlds, previews, recaps, waitingVoice, configuration, lifecycle, tabs, connections,
            runtimeDiagnostics, matchAdministration));
        roomPresence.bind(WaitingRoomPorts.assemble(server, configuration, connections, setupAccess, matchMapSources,
            matchPresets, observers, observerCoordinator, worldHost::waitingAnchor, waitingVoice, routedPacketSender, assetSendScheduler,
            matchRuntime, matchAccess, roomPresence, shutdown, hostedMaps, context != null,
            context == null ? null : context.owner(), stopping::get,
            lobbyRoomPort(server, publicLobby, scenes, roomPresence, stopState::get, tutorials, mapAdmin, previews, lobbyReleaseAdministration)));
        connections.bind(PlayerConnectionPorts.assemble(matchAccess, matchRuntime, waitingRoster,
            configuration, startup, matchAdministration, voice, lifecycle, observers, observerCoordinator, tabs, recaps,
            roomPresence, worldAccess, scenes, worldHost::waitingAnchor, automaticObservers, previews, editorWorlds,
            setupApplications, context != null, waitingAccess::require, eligibleForNextMatch));
        connections.bindTutorials(tutorials);
        if (hostedMaps != null) hostedMaps.bind(new HostedMapService.Capabilities(roomPresence::epoch,
            waitingAccess::waiting, configuration, routedPacketSender));
            return new GameManager(
            new ServerOwners(
                server, hostedContext, stopping, packetSender, routedPacketSender, nextTick, participantNetwork, diagnostics, runtimeDiagnostics, supervisor, commandVisibility, spatialContexts, spatialAssets, assetSendScheduler, atmosphere),
            new MatchOwners(
                matchRuntime, matchAccess, startup, matchPortals, shutdown, matchActions, locatorPolicy, observers, visibility, observerCoordinator, observerInteractions, tabs, hands, itemThrows, voice, sessions, recaps, matchAdministration),
            new RoomOwners(
                configuration, roomPresence, waitingVoice, publishedCartography, setupApplications, setupAccess, connections, previews, mapOperations, automaticObservers, waitingRoster, waitingRosterStore, hostedMaps, content, rosterAllocator, rosterPlanner, rosterConfigurationValidator, rosterAnalysis, roleSynergyValidator, rosterEditor, matchPresets, lobbySetupAccess, lifecycle, nextMatchRoles, lobbyCartography, waitingAccess),
            new WorldOwners(
                maps, matchMapSources, mapAdmin, editorWorlds, editorRuntimes, editorAcoustics, worldAccess, lobbyAccess, worldHost, publicLobby, tutorials, lobbyReleases, lobbyReleaseAdministration, worldConfigPath, scenes, templateStore, acousticArtifacts, panoramas, panoramaService, packageExports, lanListing, recovery, mapStorage, deletionTransactions, mapSaveTransactions, mapRecovery));
    }

    private static WaitingRoomPorts.Lobby lobbyRoomPort(MinecraftServer server, PublicLobbyCoordinator lobby,
            PlayerSceneTransitionService scenes, WaitingRoomCoordinator room, java.util.function.BooleanSupplier stopping,
            TutorialOrchestrator tutorials, MapAdministrationService maps, MapPreviewCoordinator previews,
            net.methanium.veiled.server.lobby.LobbyReleaseAdministration releases) {
        var administration = new LobbyAdministrationService(server, lobby, room.epoch(), stopping);
        var projector = new LobbyStatusProjector(lobby, administration, tutorials, releases);
        return new WaitingRoomPorts.Lobby() {
            public LobbyAvailability availability() { return lobby.availability(); }
            public boolean inPublicLobby(ServerPlayer player) {
                return lobby.readyLobby().filter(runtime -> runtime.contains(player)).isPresent();
            }
            public boolean inRecovery(ServerPlayer player) { return scenes.inRecovery(player); }
            public boolean isFallbackWaiting(ServerPlayer player) { return scenes.isFallbackWaiting(player); }
            public boolean editor(UUID player) { return maps.hasActiveSession(player); }
            public boolean preview(UUID player) { return previews.hasMapPreview(player); }
            public LobbyStatusView view(ServerPlayer player, LobbyAvailability availability) {
                return projector.view(player, availability);
            }
            public LobbyAdministrationService administration() { return administration; }
        };
    }
}
