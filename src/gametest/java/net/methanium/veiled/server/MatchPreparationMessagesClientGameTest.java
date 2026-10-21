package net.methanium.veiled.server;

import java.lang.reflect.Proxy;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.atomic.AtomicReference;
import java.util.function.Consumer;
import net.fabricmc.fabric.api.client.gametest.v1.FabricClientGameTest;
import net.fabricmc.fabric.api.client.gametest.v1.context.ClientGameTestContext;
import net.fabricmc.fabric.api.client.message.v1.ClientReceiveMessageEvents;
import net.methanium.veiled.game.MatchId;
import net.methanium.veiled.world.*;

@SuppressWarnings("UnstableApiUsage")
public final class MatchPreparationMessagesClientGameTest implements FabricClientGameTest {
    @Override
    public void runTest(ClientGameTestContext context) {
        var captured = new AtomicReference<List<String>>(new CopyOnWriteArrayList<>());
        ClientReceiveMessageEvents.GAME.register((message, overlay) -> {
            var messages = captured.get();
            if (messages != null) messages.add(message.getString());
        });
        try (var world = context.worldBuilder().create()) {
            context.waitFor(client -> client.player != null);
            UUID playerId = context.computeOnClient(client -> client.player.getUUID());
            world.getServer().runOnServer(server -> {
                var manager = ServerRuntime.get(server);
                failPreparation(manager, playerId, false);
                failPreparation(manager, null, false);
                failPreparation(manager, playerId, true);
            });
            context.waitFor(client -> captured.get().stream().anyMatch(message -> message.contains("VALIDATING_ACOUSTICS")
                && message.contains("Player slots 0 and 1 share the same night room")));
            context.waitFor(client -> captured.get().stream().anyMatch(message -> message.contains("timed out")
                && message.contains("LOADING_CHUNKS")));
        } finally {
            captured.set(null);
        }
    }

    private static void failPreparation(GameManager manager, UUID initiator, boolean timeout) {
        var worlds = (WorldHost) Proxy.newProxyInstance(WorldHost.class.getClassLoader(), new Class<?>[]{WorldHost.class},
            (proxy, method, arguments) -> switch (method.getName()) {
                case "createMatchWorldAsync" -> CompletableFuture.completedFuture(null);
                case "prepareMatchWorld" -> {
                    if (timeout) yield new CompletableFuture<PreparedMatchRuntime>();
                    @SuppressWarnings("unchecked")
                    var progress = (Consumer<MatchPreparationProgress>) arguments[1];
                    progress.accept(MatchPreparationProgress.stage(MatchPreparationStage.VALIDATING_ACOUSTICS));
                    yield CompletableFuture.failedFuture(new IllegalStateException("Player slots 0 and 1 share the same night room"));
                }
                default -> throw new UnsupportedOperationException(method.getName());
            });
        long tick = manager.server.getTickCount();
        var clock = new java.util.concurrent.atomic.AtomicLong();
        var pending = new MatchStartupCoordinator.PendingMatchStart(MatchId.create(), initiator, tick, clock::get);
        pending.prepare(worlds, null, () -> false, Runnable::run, ignored -> {
            throw new AssertionError("Failed preparation constructed a session");
        }, () -> tick);
        manager.startup.pendingMatchStart = pending;
        if (timeout) clock.set(java.util.concurrent.TimeUnit.MILLISECONDS.toNanos(manager.worldHost.preparationTimeouts().chunkLoadMillis()) + 1);
        manager.startup.finishPendingMatchStart(tick);
        if (manager.startup.pendingMatchStart != null || manager.startup.activeMatch != null) {
            throw new AssertionError("Failed preparation retained a match");
        }
    }
}
