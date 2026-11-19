package net.methanium.veiled.server;

import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import net.fabricmc.fabric.api.client.gametest.v1.FabricClientGameTest;
import net.fabricmc.fabric.api.client.gametest.v1.context.ClientGameTestContext;
import net.methanium.veiled.client.locator.ClientLocatorBarState;
import net.methanium.veiled.config.model.LocatorBarMode;
import net.methanium.veiled.map.model.position.PositionRegion;
import net.methanium.veiled.network.payload.gameplay.spatial.LocatorPresentationPayload;
import net.methanium.veiled.server.audience.ObserverMode;
import net.minecraft.client.DeltaTracker;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.gui.contextualbar.LocatorBar;
import net.minecraft.client.renderer.state.gui.BlitRenderState;
import net.minecraft.client.renderer.state.gui.GuiRenderState;
import net.minecraft.core.BlockPos;
import net.minecraft.world.waypoints.TrackedWaypoint;
import net.minecraft.world.waypoints.Waypoint;

@SuppressWarnings("UnstableApiUsage")
public final class LocatorBarClientGameTest implements FabricClientGameTest {
    @Override public void runTest(ClientGameTestContext context) {
        try (var world = context.worldBuilder().create()) {
            context.waitFor(client -> client.player != null && client.gui.screen() == null);
            context.waitTicks(5);
            var match = new ObserverTestMatch[1];
            UUID playerId = context.computeOnClient(client -> client.player.getUUID());
            try {
                world.getServer().runOnServer(server -> {
                    var player = server.getPlayerList().getPlayer(playerId);
                    var spawn = new PositionRegion(player.getX(), player.getY(), player.getZ(), 0, 0, 1);
                    match[0] = new ObserverTestMatch(ServerRuntime.get(server), player.level(), spawn, List.of(playerId));
                    match[0].session.views().resynchronize(playerId);
                });
                context.waitFor(client -> ClientLocatorBarState.presentation() != null);
                context.runOnClient(client -> {
                    var snapshot = ClientLocatorBarState.presentation();
                    if (!snapshot.matchId().equals(match[0].session.matchId().value()) || snapshot.mode() != LocatorBarMode.DOTS
                            || snapshot.mapDiameter() != 64) throw new AssertionError("Participant did not receive match presentation");
                    ClientLocatorBarState.clear();
                });
                world.getServer().runOnServer(server -> ServerRuntime.get(server).connections().resynchronize(playerId));
                context.waitFor(client -> ClientLocatorBarState.presentation() != null);
                context.runOnClient(LocatorBarClientGameTest::checkNativeRendering);
                world.getServer().runOnServer(server -> {
                    match[0].session.views().sessionEnded(playerId);
                    match[0].close();
                    match[0] = null;
                });
                context.waitFor(client -> ClientLocatorBarState.presentation() == null);
                world.getServer().runOnServer(server -> {
                    var player = server.getPlayerList().getPlayer(playerId);
                    var spawn = new PositionRegion(player.getX(), player.getY(), player.getZ(), 0, 0, 1);
                    var manager = ServerRuntime.get(server);
                    match[0] = new ObserverTestMatch(manager, player.level(), spawn, List.of(UUID.randomUUID()));
                    manager.observerLifecycle().observe(player, ObserverMode.NORMAL);
                });
                context.waitFor(client -> ClientLocatorBarState.presentation() != null);
                context.runOnClient(client -> {
                    if (!ClientLocatorBarState.presentation().matchId().equals(match[0].session.matchId().value()))
                        throw new AssertionError("Observer received a stale match presentation");
                });
                world.getServer().runOnServer(server -> ServerRuntime.get(server).observerLifecycle().leave(server.getPlayerList().getPlayer(playerId)));
                context.waitFor(client -> ClientLocatorBarState.presentation() == null);
            } finally {
                world.getServer().runOnServer(server -> { if (match[0] != null) match[0].close(); });
                context.runOnClient(client -> ClientLocatorBarState.clear());
            }
        }
    }

    private static void checkNativeRendering(Minecraft client) {
        var saved = ClientLocatorBarState.presentation();
        var manager = client.getConnection().getWaypointManager();
        var position = client.player.position().add(client.player.getLookAngle().scale(20));
        var waypoint = TrackedWaypoint.setPosition(UUID.randomUUID(), new Waypoint.Icon(), BlockPos.containing(position));
        manager.trackWaypoint(waypoint);
        try {
            ClientLocatorBarState.clear();
            var vanilla = markers(client);
            if (vanilla.isEmpty()) throw new AssertionError("Test waypoint is outside the native locator view");
            ClientLocatorBarState.receive(new LocatorPresentationPayload(saved.matchId(), LocatorBarMode.OFF, 64));
            if (!markers(client).isEmpty()) throw new AssertionError("Off mode drew waypoint markers or height arrows");
            ClientLocatorBarState.receive(saved);
            var dots = markers(client);
            if (dots.size() != vanilla.size()) throw new AssertionError("Dot replacement changed native marker filtering");
            ClientLocatorBarState.receive(new LocatorPresentationPayload(saved.matchId(), LocatorBarMode.HEADS, 64));
            var fallback = markers(client);
            if (!dots.equals(fallback)) throw new AssertionError("Missing player skin did not fall back to the same dot");
            manager.untrackWaypoint(waypoint);
            if (!markers(client).isEmpty()) throw new AssertionError("Replacement resurrected a waypoint removed by vanilla");
        } finally {
            manager.untrackWaypoint(waypoint);
            ClientLocatorBarState.receive(saved);
        }
    }

    private static List<String> markers(Minecraft client) {
        var state = new GuiRenderState();
        var graphics = new GuiGraphicsExtractor(client, state, 0, 0);
        new LocatorBar(client).extractRenderState(graphics, DeltaTracker.ZERO);
        var result = new ArrayList<String>();
        state.forEachElement(element -> {
            if (element instanceof BlitRenderState blit)
                result.add(blit.x0() + "," + blit.y0() + "," + blit.x1() + "," + blit.y1() + "," + blit.color());
        }, GuiRenderState.TraverseRange.ALL);
        return result;
    }
}
