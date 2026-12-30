package net.methanium.veiled.spatial;

import net.minecraft.server.level.ServerPlayer;
import net.methanium.veiled.network.payload.gameplay.spatial.NavigationPieceFragmentPayload;
import net.methanium.veiled.network.payload.gameplay.spatial.NavigationPieceAddress;
import net.methanium.veiled.network.payload.gameplay.spatial.NavigationManifestPayload;
import net.methanium.veiled.map.spatial.SpatialMetadata;
import net.methanium.veiled.map.spatial.NamedLocation;
import net.methanium.veiled.config.model.GameConfigs;
import net.methanium.veiled.map.model.geometry.VerticalPlayBounds;
import net.methanium.veiled.map.model.geometry.CircularPlayArea;
import net.methanium.veiled.map.model.MapKind;
import net.methanium.veiled.map.model.MapDefinition;
import net.methanium.veiled.infrastructure.navigation.storage.NavigationValidationInput;
import net.methanium.veiled.fixtures.NavigationFloors;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import net.fabricmc.fabric.api.client.gametest.v1.FabricClientGameTest;
import net.fabricmc.fabric.api.client.gametest.v1.context.ClientGameTestContext;
import net.fabricmc.fabric.api.networking.v1.ServerPlayNetworking;
import net.methanium.veiled.client.cartography.ClientCartographyState;
import net.methanium.veiled.client.cartography.ClientLiveCartographyState;
import net.methanium.veiled.client.navigation.ClientNavigationService;
import net.methanium.veiled.client.session.ClientGameState;
import net.methanium.veiled.client.session.ClientSpatialState;
import net.methanium.veiled.infrastructure.navigation.runtime.NavigationTransferData;
import net.methanium.veiled.infrastructure.navigation.storage.NavigationArtifactStore;
import net.methanium.veiled.infrastructure.navigation.storage.NavigationSourceLease;
import net.methanium.veiled.map.cartography.model.CartographyDefinition;
import net.methanium.veiled.map.cartography.model.MapDrawing;
import net.methanium.veiled.map.cartography.model.MapPage;
import net.methanium.veiled.map.cartography.model.MapProjection;
import net.methanium.veiled.map.model.position.PositionAnchor;
import net.methanium.veiled.map.model.position.PositionRegion;
import net.methanium.veiled.map.model.position.PositionTarget;
import net.methanium.veiled.network.codec.cartography.LiveMapPagesCodec;
import net.methanium.veiled.network.payload.spatial.BoundaryPayload;
import net.methanium.veiled.network.payload.spatial.GuidancePayload;
import net.methanium.veiled.network.payload.spatial.LiveMapPagesProtocol;
import net.methanium.veiled.network.payload.spatial.SpatialContextPayload;
import net.methanium.veiled.server.ServerRuntime;
import net.methanium.veiled.server.spatial.LiveMapPagesDelivery;
import net.methanium.veiled.server.spatial.SpatialNavigationDelivery;
import net.methanium.veiled.server.spatial.VoiceRoutingRegistry;
import net.minecraft.network.protocol.game.ServerboundClientCommandPacket;

@SuppressWarnings("UnstableApiUsage")
public final class SpatialContextClientGameTest implements FabricClientGameTest {
    @Override public void runTest(ClientGameTestContext test) {
        var navigationLease = new NavigationSourceLease[1];
        var navigationWorker = new net.methanium.veiled.infrastructure.world.worker.WorldIoExecutor();
        try (var world = test.worldBuilder().createServer(net.methanium.veiled.TestServerProperties.ephemeralPort()); var connection = world.connect()) {
            test.waitFor(client -> client.player != null && client.gui.screen() == null);
            var playerId = test.computeOnClient(client -> client.player.getUUID());
            var lobby = SpatialContextId.create();
            var oldUpdate = new SpatialContextUpdate[1];
            var navigationData = new NavigationTransferData[1];
            var cartography = new LiveMapPagesDelivery[1];
            var oldCartography = new LiveMapPagesProtocol.Root[1];
            world.runOnServer(server -> {
                var player = server.getPlayerList().getPlayer(playerId);
                var manager = ServerRuntime.get(server);
                var view = new SpatialContextView(lobby, SpatialContextKind.PUBLIC_LOBBY,
                    player.level().dimension().identifier().toString(), "spatial-test", 1, 1);
                var spawn = new PositionRegion(player.getX(), player.getY(), player.getZ(), 0, 0, .2);
                var approach = new PositionRegion(new PositionTarget(
                    new PositionAnchor(player.getX() + 2, player.getY(), player.getZ(), 0, 0), .2, 1));
                var map = new MapDefinition(MapDefinition.CURRENT_SCHEMA, "spatial-test", "Spatial test", "spatial-test",
                    new CircularPlayArea(player.getX(), player.getZ(), 16),
                    new VerticalPlayBounds(player.getBlockY() - 4, player.getBlockY() + 4), spawn, List.of(), List.of(),
                    GameConfigs.standard(), 1, null, null, 1, MapKind.LOBBY,
                    new SpatialMetadata(List.of(new NamedLocation("approach", "veiled.tutorial.status.active", approach)), List.of()));
                try {
                    var root = server.getWorldPath(net.minecraft.world.level.storage.LevelResource.ROOT).resolve("test-navigation");
                    var store = new NavigationArtifactStore(root);
                    store.save(map.worldTemplateId(), 1, NavigationFloors.stage(store, map));
                    navigationLease[0] = store.loadSource(map.worldTemplateId(), 1, NavigationValidationInput.from(map), () -> {}, null, closed -> {});
                } catch (java.io.IOException failure) {
                    throw new java.io.UncheckedIOException(failure);
                }
                var data = new NavigationTransferData(navigationLease[0], navigationWorker);
                navigationData[0] = data;
                manager.spatialContexts().attach(player, view);
                oldUpdate[0] = manager.spatialContexts().current(player);
                var transport = player.connection;
                try {
                    player.connection = null;
                    manager.spatialContexts().publish(server);
                } finally {
                    player.connection = transport;
                }
                if (manager.spatialContexts().canPublishDependents(player, lobby, oldUpdate[0].contextSequence()))
                    throw new AssertionError("The failed context send allowed dependent packets");
                manager.spatialContexts().publish(server);
                var delivery = new SpatialNavigationDelivery(server, manager.spatialContexts(), view, data);
                manager.spatialContexts().guidance(player, "approach", approach.target());
                var page = new MapPage("lobby", "Lobby", 64, 64, new MapProjection(0, 0, 32, 32, 1, 1),
                    MapDrawing.empty(), List.of(), List.of());
                var book = new CartographyDefinition("lobby", false, CartographyDefinition.PageFallback.LAST_OPENED, List.of(page));
                var scope = new LiveMapPagesProtocol.Scope(lobby.value(), oldUpdate[0].contextSequence(),
                    view.metadataRevision(), UUID.randomUUID());
                oldCartography[0] = new LiveMapPagesProtocol.Root(scope, LiveMapPagesCodec.root(book));
                cartography[0] = new LiveMapPagesDelivery(server, manager.spatialContexts(), view, book);
                try {
                    player.connection = null;
                    delivery.tick(List.of(player), ignored -> List.of(0));
                    cartography[0].tick(List.of(player));
                } finally {
                    player.connection = transport;
                }
                delivery.tick(List.of(player), ignored -> List.of(0));
            });
            test.waitFor(client -> navigationField("downloads") != null);
            test.waitFor(client -> ClientSpatialState.target() != null
                && ClientSpatialState.target().targetId().equals("approach"));
            // No runtime serves this context's pieces, so guidance keeps waiting for them.
            test.waitFor(client -> ClientNavigationService.status() == ClientNavigationService.Status.LOADING);
            for (int i = 0; i < 200 && !test.computeOnClient(client -> liveMapReady()); i++) {
                world.runOnServer(server -> cartography[0].tick(List.of(server.getPlayerList().getPlayer(playerId))));
                test.waitTick();
            }
            test.runOnClient(client -> {
                if (!liveMapReady()) throw new AssertionError("Lobby cartography did not become ready: " + ClientLiveCartographyState.state());
                var target = ClientSpatialState.target();
                if (target == null || !target.targetId().equals("approach") || navigationField("downloads") == null)
                    throw new AssertionError("Lobby target or navigation disappeared while cartography loaded");
                if (ClientGameState.inGame()) throw new AssertionError("Lobby spatial delivery created match presentation");
            });
            world.runOnServer(server -> {
                var player = server.getPlayerList().getPlayer(playerId);
                var volume = new net.methanium.veiled.position.boundary.BoundaryVolume("lobby", net.methanium.veiled.position.boundary.BoundaryReason.MAP,
                    new net.methanium.veiled.map.model.geometry.CircularPlayArea(player.getX(), player.getZ(), .6),
                    new net.methanium.veiled.position.boundary.VerticalPolicy.Unbounded());
                var update = new BoundaryUpdate(lobby, oldUpdate[0].contextSequence(), 2,
                    new net.methanium.veiled.position.boundary.BoundarySnapshot(List.of(volume)));
                ServerPlayNetworking.send(player, new BoundaryPayload(update));
            });
            test.waitFor(client -> net.methanium.veiled.client.boundary.ClientBoundaryState.readyFor(lobby, oldUpdate[0].contextSequence(), 2));
            var replacement = SpatialContextId.create();
            world.runOnServer(server -> {
                var player = server.getPlayerList().getPlayer(playerId);
                var contexts = ServerRuntime.get(server).spatialContexts();
                cartography[0].forget(player);
                contexts.clear(player);
                contexts.attach(player, new SpatialContextView(replacement, SpatialContextKind.PUBLIC_LOBBY,
                    player.level().dimension().identifier().toString(), "replacement", 1, 1));
                contexts.guidance(player, "new-objective", new PositionRegion(player.getX() + 3, player.getY(), player.getZ(), 0, 0, 1).target());
                contexts.publish(server);
                ServerPlayNetworking.send(player, new SpatialContextPayload(oldUpdate[0]));
                sendOldNavigation(player, oldUpdate[0], navigationData[0]);
                ServerPlayNetworking.send(player, oldCartography[0]);
                ServerPlayNetworking.send(player, new net.methanium.veiled.network.payload.match.SessionEndedPayload(UUID.randomUUID()));
            });
            test.waitFor(client -> ClientSpatialState.context() != null && ClientSpatialState.context().id().equals(replacement)
                && ClientSpatialState.target() != null && ClientSpatialState.target().targetId().equals("new-objective")
                && navigationField("downloads") == null);
            test.waitTicks(5);
            test.runOnClient(client -> {
                if (!ClientSpatialState.context().id().equals(replacement) || navigationField("downloads") != null)
                    throw new AssertionError("Delayed match/navigation packets replaced a newer lobby attachment");
                if (ClientLiveCartographyState.book() != null) throw new AssertionError("The old context retained its live map");
            });
            var previousPreference = world.computeOnServer(server -> ServerRuntime.get(server).connections().waitingRosterEntries()
                .stream().filter(entry -> entry.playerId().equals(playerId)).findFirst().map(entry -> entry.state())
                .orElse(net.methanium.veiled.connection.JoinState.UNDECIDED));
            try {
                var optOut = world.computeOnServer(server -> {
                    var player = server.getPlayerList().getPlayer(playerId);
                    return ServerRuntime.get(server).connections().explicitlyLeave(playerId, player.getGameProfile().name());
                });
                test.waitFor(client -> optOut.isDone());
                optOut.join();
                var respawnSequence = new long[1];
                world.runOnServer(server -> {
                    var previous = server.getPlayerList().getPlayer(playerId);
                    var manager = ServerRuntime.get(server);
                    var contexts = manager.spatialContexts();
                    var voice = VoiceRoutingRegistry.forServer(server);
                    var previousUpdate = contexts.current(previous);
                    if (manager.connections().restrictedPlayer(previous))
                        throw new AssertionError("Player still subject to roster-based restriction");
                    voice.attach(previous, playerId, replacement, net.methanium.veiled.infrastructure.voice.SpatialVoiceSnapshot.Status.ACTIVE,
                        net.methanium.veiled.infrastructure.voice.SpatialVoiceSnapshot.Role.PARTICIPANT);
                    previous.setHealth(0);
                    previous.connection.handleClientCommand(new ServerboundClientCommandPacket(ServerboundClientCommandPacket.Action.PERFORM_RESPAWN));
                    var respawned = server.getPlayerList().getPlayer(playerId);
                    if (respawned == previous || respawned.connection != previous.connection)
                        throw new AssertionError("Respawn did not replace the player on the existing connection");
                    respawnSequence[0] = contexts.current(respawned).contextSequence();
                    if (respawnSequence[0] <= previousUpdate.contextSequence() || contexts.hasConnection(previous))
                        throw new AssertionError("Respawn did not transfer the connection sequence");
                    if (voice.snapshot().endpoint(previous) != null || voice.snapshot().endpoint(respawned) == null)
                        throw new AssertionError("Respawn did not transfer voice ownership");
                    contexts.publish(server);
                    ServerPlayNetworking.send(respawned, new SpatialContextPayload(previousUpdate));
                    var retiredTarget = new GuidanceTarget(replacement, "old-objective", 30,
                        new PositionRegion(previous.getX() + 3, previous.getY(), previous.getZ(), 0, 0, 1).target());
                    ServerPlayNetworking.send(respawned, new GuidancePayload(new GuidanceUpdate(replacement, previousUpdate.contextSequence(),
                        retiredTarget.targetRevision(), Optional.of(retiredTarget))));
                    sendOldNavigation(respawned, oldUpdate[0], navigationData[0]);
                    ServerPlayNetworking.send(respawned, oldCartography[0]);
                });
                test.waitFor(client -> ClientSpatialState.sequence() >= respawnSequence[0]);
                test.waitTicks(5);
                test.runOnClient(client -> {
                    var context = ClientSpatialState.context();
                    if (context != null && (context.id().equals(lobby) || context.id().equals(replacement)))
                        throw new AssertionError("Pre-respawn spatial packet restored an old attachment");
                    if (ClientSpatialState.target() != null || navigationField("downloads") != null
                            || ClientLiveCartographyState.state() != ClientCartographyState.CartographyState.UNAVAILABLE)
                        throw new AssertionError("Pre-respawn spatial packets restored old scene data");
                });
            } finally {
                var restore = world.computeOnServer(server -> {
                    var player = server.getPlayerList().getPlayer(playerId);
                    return ServerRuntime.get(server).connections().setWaitingJoinState(playerId, player.getGameProfile().name(), previousPreference);
                });
                test.waitFor(client -> restore.isDone());
                restore.join();
            }
        } finally {
            navigationWorker.close();
            if (navigationLease[0] != null) navigationLease[0].close();
        }
    }

    private static boolean liveMapReady() {
        var book = ClientLiveCartographyState.book();
        return ClientLiveCartographyState.state() == ClientCartographyState.CartographyState.READY
            && book != null && book.page("lobby") != null;
    }

    private static void sendOldNavigation(ServerPlayer player, SpatialContextUpdate old, NavigationTransferData data) {
        var context = old.context().orElseThrow();
        ServerPlayNetworking.send(player, new NavigationManifestPayload(context.id().value(), old.contextSequence(), context.dimension(),
            1, data.hash(), data.length(), List.of()));
        ServerPlayNetworking.send(player, new NavigationPieceFragmentPayload(new NavigationPieceAddress(context.id().value(),
            old.contextSequence(), data.hash(), NavigationPieceAddress.TABLE, 0), data.length(), 0, data.tableBytes()));
    }

    private static Object navigationField(String name) {
        try {
            var field = ClientNavigationService.class.getDeclaredField(name);
            field.setAccessible(true);
            return field.get(null);
        } catch (ReflectiveOperationException failure) { throw new AssertionError(failure); }
    }
}
