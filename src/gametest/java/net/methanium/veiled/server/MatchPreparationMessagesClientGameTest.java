package net.methanium.veiled.server;

import net.methanium.veiled.game.session.state.*;

import net.methanium.veiled.infrastructure.world.preparation.MatchPreparationProgress;
import net.methanium.veiled.infrastructure.world.preparation.MatchPreparationStage;
import net.methanium.veiled.infrastructure.world.preparation.PreparedMatchRuntime;

import java.lang.reflect.Proxy;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.function.Consumer;
import net.fabricmc.fabric.api.client.gametest.v1.FabricClientGameTest;
import net.fabricmc.fabric.api.client.gametest.v1.context.ClientGameTestContext;
import net.methanium.veiled.client.hud.ClientUiState;
import net.methanium.veiled.game.session.state.MatchId;
import net.methanium.veiled.infrastructure.world.*;

@SuppressWarnings("UnstableApiUsage")
public final class MatchPreparationMessagesClientGameTest implements FabricClientGameTest {
    @Override
    public void runTest(ClientGameTestContext context) {
        try (var world = context.worldBuilder().create()) {
            context.waitFor(client -> client.player != null);
            context.runOnClient(ClientUiState::clear);
            UUID playerId = context.computeOnClient(client -> client.player.getUUID());
            world.getServer().runOnServer(server -> {
                var manager = ServerRuntime.get(server);
                failPreparation(manager, playerId, false);
                failPreparation(manager, null, false);
                failPreparation(manager, playerId, true);
            });
            context.waitFor(client -> ClientUiState.errorCount() == 2);
            context.runOnClient(client -> {
                var errors = ClientUiState.errors();
                if (errors.stream().noneMatch(error -> error.details().stream().anyMatch(detail ->
                        detail.getString().contains("Player slots 0 and 1"))))
                    throw new AssertionError("Preparation lost structured validation details");
                if (errors.stream().noneMatch(error -> error.summary().getString().contains("timed out")
                        && error.summary().getString().contains("LOADING_CHUNKS")))
                    throw new AssertionError("Preparation timeout was not retained");
                for (int tick = 0; tick < 1000; tick++) ClientUiState.tick(client);
                if (ClientUiState.errorCount() != 2) throw new AssertionError("Preparation errors expired");
            });
        } finally {
            context.runOnClient(ClientUiState::clear);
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
                    yield CompletableFuture.failedFuture(new net.methanium.veiled.map.validation.MapCompilationException(
                        new net.methanium.veiled.map.validation.ValidationIssue(
                            net.methanium.veiled.map.validation.IssueSeverity.ERROR, "map.acoustic.shared_house_room",
                            "acoustics.houses", List.of("0", "1"))));
                }
                default -> throw new UnsupportedOperationException(method.getName());
            });
        long tick = manager.server.getTickCount();
        var clock = new java.util.concurrent.atomic.AtomicLong();
        var pending = new MatchStartupCoordinator.PendingMatchStart(MatchId.create(), initiator, tick, clock::get);
        pending.prepare(worlds, null, () -> false, Runnable::run, ignored -> {
            throw new AssertionError("Failed preparation constructed a session");
        }, () -> tick);
        manager.matchRuntime.replacePendingForFixture(pending);
        if (timeout) clock.set(java.util.concurrent.TimeUnit.MILLISECONDS.toNanos(manager.worldHost.preparationTimeouts().chunkLoadMillis()) + 1);
        manager.startup.finishPendingMatchStart(tick);
        if (manager.matchRuntime.pending() != null || manager.matchRuntime.active() != null) {
            throw new AssertionError("Failed preparation retained a match");
        }
    }
}
