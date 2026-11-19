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
import net.methanium.veiled.network.codec.cartography.CartographyCodec;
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
import net.minecraft.world.phys.Vec3;

@SuppressWarnings("UnstableApiUsage")
public final class SpatialContextClientGameTest implements FabricClientGameTest {
    @Override public void runTest(ClientGameTestContext test) {
        try (var world = test.worldBuilder().createServer(net.methanium.veiled.TestServerProperties.ephemeralPort()); var connection = world.connect()) {
            test.waitFor(client -> client.player != null && client.gui.screen() == null);
            var playerId = test.computeOnClient(client -> client.player.getUUID());
            var lobby = SpatialContextId.create();
            var oldUpdate = new SpatialContextUpdate[1];
            var graphData = new NavigationTransferData[1];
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
                byte[] bytes;
                try { bytes = NavigationArtifactCodec.encode(graph); }
                catch (java.io.IOException failure) { throw new java.io.UncheckedIOException(failure); }
                var data = new NavigationTransferData(new LoadedNavigationArtifact(graph, bytes, NavigationArtifactCodec.hash(bytes)));
                graphData[0] = data;
                var delivery = new SpatialNavigationDelivery(server, manager.spatialContexts(), view, data);
                delivery.tick(List.of(player), ignored -> new NavigationAccessSnapshot(0, true, Set.of()));
                oldUpdate[0] = manager.spatialContexts().current(player);
                manager.spatialContexts().guidance(player, "approach", new PositionTarget(new PositionAnchor(b.position().x, b.position().y, b.position().z, 0, 0), .2, 1));
                var page = new MapPage("lobby", "Lobby", 64, 64, new MapProjection(0, 0, 32, 32, 1, 1),
                    MapDrawing.empty(), List.of(), List.of());
                var book = new CartographyDefinition("lobby", false, CartographyDefinition.PageFallback.LAST_OPENED, List.of(page));
                var cartography = new LiveCartographyDelivery(server, manager.spatialContexts(), view, book);
                cartography.tick(List.of(player));
                cartography.request(player, lobby.value(), oldUpdate[0].contextSequence(), CartographyCodec.hash(CartographyCodec.encode(book)));
                cartography.tick(List.of(player));
            });
            test.waitFor(client -> navigationField(net.methanium.veiled.client.navigation.NavigationGraphReceiver.class, "transfer") != null
                || navigationField(ClientNavigationService.class, "graph") != null);
            world.runOnServer(server -> {
                var player = server.getPlayerList().getPlayer(playerId);
                var data = graphData[0];
                for (int index = 0; index < data.fragments(); index++)
                    ServerPlayNetworking.send(player, new NavigationGraphFragmentPayload(lobby.value(), oldUpdate[0].contextSequence(), data.hash(), index, data.fragment(index)));
            });
            test.waitFor(client -> ClientSpatialState.target() != null && !route().waypoints().isEmpty()
                && ClientLiveCartographyState.state() == ClientCartographyState.CartographyState.READY);
            test.runOnClient(client -> {
                if (ClientGameState.inGame()) throw new AssertionError("Lobby spatial delivery created match presentation");
            });
            var replacement = SpatialContextId.create();
            world.runOnServer(server -> {
                var player = server.getPlayerList().getPlayer(playerId);
                var contexts = ServerRuntime.get(server).spatialContexts();
                contexts.clear(player);
                contexts.attach(player, new SpatialContextView(replacement, SpatialContextKind.PUBLIC_LOBBY,
                    player.level().dimension().identifier().toString(), "replacement", 1, 1));
                contexts.guidance(player, "new-objective", new PositionRegion(player.getX() + 3, player.getY(), player.getZ(), 0, 0, 1).target());
                ServerPlayNetworking.send(player, new SpatialContextPayload(oldUpdate[0]));
                var data = graphData[0];
                ServerPlayNetworking.send(player, new NavigationGraphFragmentPayload(lobby.value(), oldUpdate[0].contextSequence(), data.hash(), 0, data.fragment(0)));
                ServerPlayNetworking.send(player, new net.methanium.veiled.network.payload.match.SessionEndedPayload(UUID.randomUUID()));
            });
            test.waitFor(client -> ClientSpatialState.context() != null && ClientSpatialState.context().id().equals(replacement)
                && ClientSpatialState.target() != null && ClientSpatialState.target().targetId().equals("new-objective"));
            test.waitTicks(5);
            test.runOnClient(client -> {
                if (!ClientSpatialState.context().id().equals(replacement) || !route().waypoints().isEmpty())
                    throw new AssertionError("Delayed match/graph packets replaced a newer lobby attachment");
                if (ClientLiveCartographyState.book() != null) throw new AssertionError("The old context retained its live map");
            });
        }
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
