package net.methanium.veiled.spatial;

import net.methanium.veiled.server.*;

import net.methanium.veiled.map.cartography.model.*;

import net.methanium.veiled.client.cartography.*;
import net.methanium.veiled.client.session.*;

import net.methanium.veiled.map.model.position.PositionAnchor;
import net.methanium.veiled.map.model.position.PositionRegion;
import net.methanium.veiled.map.model.position.PositionTarget;

import java.util.*;
import net.fabricmc.fabric.api.client.gametest.v1.FabricClientGameTest;
import net.fabricmc.fabric.api.client.gametest.v1.context.ClientGameTestContext;
import net.fabricmc.fabric.api.networking.v1.ServerPlayNetworking;
import net.methanium.veiled.client.*;
import net.methanium.veiled.client.navigation.ClientNavigationService;
import net.methanium.veiled.infrastructure.navigation.geometry.*;
import net.methanium.veiled.infrastructure.navigation.compilation.*;
import net.methanium.veiled.infrastructure.navigation.graph.*;
import net.methanium.veiled.infrastructure.navigation.search.*;
import net.methanium.veiled.infrastructure.navigation.runtime.*;
import net.methanium.veiled.infrastructure.navigation.storage.*;
import net.methanium.veiled.network.codec.cartography.*;
import net.methanium.veiled.network.codec.common.*;
import net.methanium.veiled.network.codec.gameplay.*;
import net.methanium.veiled.network.codec.reference.*;
import net.methanium.veiled.network.codec.setup.*;
import net.methanium.veiled.network.payload.gameplay.action.*;
import net.methanium.veiled.network.payload.gameplay.feedback.*;
import net.methanium.veiled.network.payload.gameplay.meeting.*;
import net.methanium.veiled.network.payload.gameplay.shop.*;
import net.methanium.veiled.network.payload.gameplay.spatial.*;
import net.methanium.veiled.network.payload.setup.map.*;
import net.methanium.veiled.network.payload.setup.room.*;
import net.methanium.veiled.network.payload.setup.roster.*;
import net.methanium.veiled.network.payload.setup.settings.*;
import net.methanium.veiled.network.payload.setup.snapshot.*;
import net.methanium.veiled.network.projection.gameplay.*;
import net.methanium.veiled.network.projection.reference.*;
import net.methanium.veiled.network.receiver.documents.*;
import net.methanium.veiled.network.receiver.gameplay.*;
import net.methanium.veiled.network.receiver.inventory.*;
import net.methanium.veiled.network.receiver.mapeditor.*;
import net.methanium.veiled.network.receiver.photography.*;
import net.methanium.veiled.network.receiver.setup.*;
import net.methanium.veiled.network.receiver.spatial.*;
import net.methanium.veiled.network.payload.spatial.*;
import net.methanium.veiled.server.spatial.*;
import net.methanium.veiled.spatial.*;
import net.minecraft.network.protocol.game.ServerboundClientCommandPacket;
import net.minecraft.world.phys.Vec3;

@SuppressWarnings("UnstableApiUsage")
public final class SpatialContextClientGameTest implements FabricClientGameTest {
    @Override public void runTest(ClientGameTestContext test) {
        var graphLease = new NavigationSourceLease[1];
        var graphBytes = new byte[1][];
        var graphWorker = new net.methanium.veiled.infrastructure.world.worker.WorldIoExecutor();
        try (var world = test.worldBuilder().createServer(net.methanium.veiled.TestServerProperties.ephemeralPort()); var connection = world.connect()) {
            test.waitFor(client -> client.player != null && client.gui.screen() == null);
            var playerId = test.computeOnClient(client -> client.player.getUUID());
            var lobby = SpatialContextId.create();
            var oldUpdate = new SpatialContextUpdate[1];
            var graphData = new NavigationTransferData[1];
            var cartography = new LiveMapPagesDelivery[1];
            var oldCartography = new LiveMapPagesProtocol.Root[1];
            world.runOnServer(server -> {
                var player = server.getPlayerList().getPlayer(playerId);
                var manager = ServerRuntime.get(server);
                var view = new SpatialContextView(lobby, SpatialContextKind.PUBLIC_LOBBY,
                    player.level().dimension().identifier().toString(), "spatial-test", 1, 1);
                var a = new NavigationNode(0, player.position());
                var b = new NavigationNode(1, player.position().add(2, 0, 0));
                var graph = new NavigationGraph(1, NavigationGraph.STANDARD_PLAYER, List.of(a, b),
                    List.of(List.of(new NavigationEdge(0, 1, 2, List.of(b.position()), List.of())),
                        List.of(new NavigationEdge(1, 0, 2, List.of(a.position()), List.of()))), List.of());
                try {
                    var root = server.getWorldPath(net.minecraft.world.level.storage.LevelResource.ROOT).resolve("test-navigation");
                    var store = new NavigationArtifactStore(root);
                    store.save("spatial-test", graph.revision(), graph);
                    graphBytes[0] = java.nio.file.Files.readAllBytes(store.path("spatial-test", graph.revision()));
                    graphLease[0] = store.loadSource("spatial-test", graph.revision(), List.of(), new NavigationAccounting(), () -> {}, null);
                } catch (java.io.IOException failure) {
                    throw new java.io.UncheckedIOException(failure);
                }
                var data = new NavigationTransferData(graphLease[0], graphWorker, new NavigationAccounting());
                graphData[0] = data;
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
                manager.spatialContexts().guidance(player, "approach", new PositionTarget(new PositionAnchor(b.position().x, b.position().y, b.position().z, 0, 0), .2, 1));
                var page = new MapPage("lobby", "Lobby", 64, 64, new MapProjection(0, 0, 32, 32, 1, 1),
                    MapDrawing.empty(), List.of(), List.of());
                var book = new CartographyDefinition("lobby", false, CartographyDefinition.PageFallback.LAST_OPENED, List.of(page));
                var scope = new LiveMapPagesProtocol.Scope(lobby.value(), oldUpdate[0].contextSequence(),
                    view.metadataRevision(), UUID.randomUUID());
                oldCartography[0] = new LiveMapPagesProtocol.Root(scope, LiveMapPagesCodec.root(book));
                cartography[0] = new LiveMapPagesDelivery(server, manager.spatialContexts(), view, book);
                var access = new NavigationAccessSnapshot(0, true, Set.of());
                try {
                    player.connection = null;
                    delivery.tick(List.of(player), ignored -> access);
                    cartography[0].tick(List.of(player));
                } finally {
                    player.connection = transport;
                }
                delivery.tick(List.of(player), ignored -> access);
            });
            test.waitFor(client -> navigationField(net.methanium.veiled.client.navigation.NavigationGraphReceiver.class, "transfer") != null
                || navigationField(ClientNavigationService.class, "graph") != null);
            world.runOnServer(server -> {
                var player = server.getPlayerList().getPlayer(playerId);
                var data = graphData[0];
                if (data.fragments() != 1) throw new AssertionError("Expected a single navigation fragment");
                ServerPlayNetworking.send(player, new NavigationGraphFragmentPayload(lobby.value(), oldUpdate[0].contextSequence(),
                    data.hash(), 0, graphBytes[0]));
            });
            test.waitFor(client -> ClientSpatialState.target() != null
                && ClientSpatialState.target().targetId().equals("approach"));
            test.waitFor(client -> !route().waypoints().isEmpty());
            for (int i = 0; i < 200 && !test.computeOnClient(client -> liveMapReady()); i++) {
                world.runOnServer(server -> cartography[0].tick(List.of(server.getPlayerList().getPlayer(playerId))));
                test.waitTick();
            }
            test.runOnClient(client -> {
                if (!liveMapReady()) throw new AssertionError("Lobby cartography did not become ready: " + ClientLiveCartographyState.state());
                var target = ClientSpatialState.target();
                if (target == null || !target.targetId().equals("approach") || route().waypoints().isEmpty())
                    throw new AssertionError("Lobby target or route disappeared while cartography loaded");
                if (ClientGameState.inGame()) throw new AssertionError("Lobby spatial delivery created match presentation");
                if (net.methanium.veiled.client.navigation.NavigationGraphReceiver.usage().temporaryUnits() == 0)
                    throw new AssertionError("The route planner is missing its retained allocation");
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
            test.waitFor(client -> net.methanium.veiled.client.boundary.ClientBoundaryState.readyFor(lobby, oldUpdate[0].contextSequence(), 2)
                && route().waypoints().isEmpty());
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
                var data = graphData[0];
                ServerPlayNetworking.send(player, new NavigationGraphFragmentPayload(lobby.value(), oldUpdate[0].contextSequence(), data.hash(), 0, graphBytes[0]));
                ServerPlayNetworking.send(player, oldCartography[0]);
                ServerPlayNetworking.send(player, new net.methanium.veiled.network.payload.match.SessionEndedPayload(UUID.randomUUID()));
            });
            test.waitFor(client -> ClientSpatialState.context() != null && ClientSpatialState.context().id().equals(replacement)
                && ClientSpatialState.target() != null && ClientSpatialState.target().targetId().equals("new-objective")
                && net.methanium.veiled.client.navigation.NavigationGraphReceiver.usage().temporaryUnits() == 0);
            test.waitTicks(5);
            test.runOnClient(client -> {
                if (!ClientSpatialState.context().id().equals(replacement) || !route().waypoints().isEmpty())
                    throw new AssertionError("Delayed match/graph packets replaced a newer lobby attachment");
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
                    var data = graphData[0];
                    ServerPlayNetworking.send(respawned, new SpatialContextPayload(previousUpdate));
                    var retiredTarget = new GuidanceTarget(replacement, "old-objective", 30,
                        new PositionRegion(previous.getX() + 3, previous.getY(), previous.getZ(), 0, 0, 1).target());
                    ServerPlayNetworking.send(respawned, new GuidancePayload(new GuidanceUpdate(replacement, previousUpdate.contextSequence(),
                        retiredTarget.targetRevision(), Optional.of(retiredTarget))));
                    ServerPlayNetworking.send(respawned, new NavigationGraphFragmentPayload(lobby.value(), oldUpdate[0].contextSequence(), data.hash(), 0, graphBytes[0]));
                    ServerPlayNetworking.send(respawned, oldCartography[0]);
                });
                test.waitFor(client -> ClientSpatialState.sequence() >= respawnSequence[0]);
                test.waitTicks(5);
                test.runOnClient(client -> {
                    var context = ClientSpatialState.context();
                    if (context != null && (context.id().equals(lobby) || context.id().equals(replacement)))
                        throw new AssertionError("Pre-respawn spatial packet restored an old attachment");
                    if (ClientSpatialState.target() != null || !route().waypoints().isEmpty()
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
            graphWorker.close();
            if (graphLease[0] != null) graphLease[0].close();
        }
    }

    private static boolean liveMapReady() {
        var book = ClientLiveCartographyState.book();
        return ClientLiveCartographyState.state() == ClientCartographyState.CartographyState.READY
            && book != null && book.page("lobby") != null;
    }

    private static NavigationRoute route() {
        return (NavigationRoute) navigationField(ClientNavigationService.class, "route");
    }
    private static Object navigationField(Class<?> owner, String name) {
        try {
            var field = owner.getDeclaredField(name);
            field.setAccessible(true);
            return field.get(null);
        } catch (ReflectiveOperationException failure) { throw new AssertionError(failure); }
    }
}
