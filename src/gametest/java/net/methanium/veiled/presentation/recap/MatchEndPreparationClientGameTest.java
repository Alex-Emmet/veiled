package net.methanium.veiled.presentation.recap;

import java.util.List;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import net.fabricmc.fabric.api.client.gametest.v1.FabricClientGameTest;
import net.fabricmc.fabric.api.client.gametest.v1.context.ClientGameTestContext;
import net.methanium.veiled.TestServerProperties;
import net.methanium.veiled.client.session.ClientGameState;
import net.methanium.veiled.game.session.state.MatchPhase;
import net.methanium.veiled.infrastructure.world.worker.WorldIoExecutor;
import net.methanium.veiled.map.model.position.PositionRegion;
import net.methanium.veiled.server.ObserverTestMatch;
import net.methanium.veiled.server.ServerRuntime;
import net.methanium.veiled.server.recap.ServerRecapDelivery;

@SuppressWarnings("UnstableApiUsage")
public final class MatchEndPreparationClientGameTest implements FabricClientGameTest {
    @Override
    public void runTest(ClientGameTestContext context) {
        var match = new ObserverTestMatch[1];
        try (var world = context.worldBuilder().createServer(TestServerProperties.ephemeralPort());
                var connection = world.connect()) {
            context.waitFor(client -> client.player != null && client.gui.screen() == null);
            UUID viewer = context.computeOnClient(client -> client.player.getUUID());
            var release = new CompletableFuture<Void>();
            try {
                world.runOnServer(server -> {
                    var game = ServerRuntime.get(server);
                    var player = server.getPlayerList().getPlayer(viewer);
                    var spawn = new PositionRegion(player.getX(), player.getY(), player.getZ(), 0, 0, 1);
                    var blocker = compactWorker(game.recaps()).submit(release::join);
                    if (!blocker.admitted()) throw new AssertionError("Could not gate compact result preparation");
                    match[0] = new ObserverTestMatch(game, player.level(), spawn, List.of(viewer, UUID.randomUUID()));
                    var session = match[0].session();
                    session.views().resynchronize(viewer);
                    if (!session.checkWinConditions()) throw new AssertionError("Fixture did not commit a result");
                    session.beginGameEnd();
                });
                context.waitFor(client -> {
                    var view = ClientGameState.view();
                    return view != null && view.phase() == MatchPhase.GAME_END && view.result() != null
                        && view.ticksRemaining() < 0;
                });
                context.takeScreenshot("match-result-preparing");
                context.waitTicks(16);
                world.runOnServer(server -> {
                    var end = match[0].session().matchEnd();
                    if (end.plan() != null || end.schedule() != null)
                        throw new AssertionError("Playback began while result output was still pending");
                });

                release.complete(null);
                context.waitFor(client -> {
                    var view = ClientGameState.view();
                    return view != null && view.phase() == MatchPhase.GAME_END && view.ticksRemaining() >= 0;
                });
                world.runOnServer(server -> {
                    var end = match[0].session().matchEnd();
                    if (end.plan() == null || !end.plan().complete() || end.schedule() == null)
                        throw new AssertionError("Playback did not use the completed result");
                });
                context.waitTicks(12);
                context.takeScreenshot("match-result-playing");
            } finally {
                release.complete(null);
                world.runOnServer(server -> {
                    if (match[0] == null) return;
                    match[0].session().views().sessionEnded(viewer);
                    match[0].close();
                });
            }
        }
    }

    private static WorldIoExecutor compactWorker(ServerRecapDelivery delivery) {
        try {
            var archive = ServerRecapDelivery.class.getDeclaredField("archive");
            archive.setAccessible(true);
            var owner = archive.get(delivery);
            var worker = owner.getClass().getDeclaredField("compactWorker");
            worker.setAccessible(true);
            return (WorldIoExecutor) worker.get(owner);
        } catch (ReflectiveOperationException failure) {
            throw new AssertionError("Could not find the compact result worker", failure);
        }
    }
}
