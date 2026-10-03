package net.methanium.veiled.server;

import static org.junit.jupiter.api.Assertions.*;
import java.lang.reflect.Proxy;
import java.util.Map;
import java.util.concurrent.CompletableFuture;
import org.junit.jupiter.api.Test;
import net.methanium.veiled.game.MatchId;
import net.methanium.veiled.map.RuntimeMap;
import net.methanium.veiled.world.WorldHost;
import net.methanium.veiled.world.WorldPurpose;
import net.methanium.veiled.world.PreparedMatchRuntime;
import net.methanium.veiled.position.RuntimePositionPlan;
import net.methanium.veiled.acoustic.AcousticRuntime;

class AcousticMatchStartupTest {
    private static WorldHost worlds(RuntimeMap runtime, CompletableFuture<PreparedMatchRuntime> preparation) {
        return (WorldHost) Proxy.newProxyInstance(WorldHost.class.getClassLoader(), new Class<?>[]{WorldHost.class},
            (proxy, method, arguments) -> switch (method.getName()) {
                case "createMatchWorldAsync" -> CompletableFuture.completedFuture(runtime);
                case "prepareMatchWorld" -> preparation;
                default -> throw new UnsupportedOperationException(method.getName());
            });
    }
    @Test void failedAcousticsNeverConstructASessionAndRetainRuntimeForCleanup() {
        var runtime = new RuntimeMap(null, "failed", null, WorldPurpose.MATCH);
        var pending = new MatchStartupCoordinator.PendingMatchStart(MatchId.create());
        var preparation = new CompletableFuture<PreparedMatchRuntime>();
        int[] constructions = {0};
        pending.prepare(worlds(runtime, preparation), null, () -> false, Runnable::run, prepared -> { constructions[0]++; return null; });
        preparation.completeExceptionally(new IllegalStateException("House has no valid room"));
        assertThrows(java.util.concurrent.CompletionException.class, () -> pending.ready().join());
        assertSame(runtime, pending.runtime());
        assertNull(pending.session());
        assertEquals(0, constructions[0]);
    }
    @Test void sessionFactoryOnlyReceivesCompletedPreparedRuntime() {
        var runtime = new RuntimeMap(null, "ready", null, WorldPurpose.MATCH);
        var pending = new MatchStartupCoordinator.PendingMatchStart(MatchId.create());
        var preparation = new CompletableFuture<PreparedMatchRuntime>();
        int[] constructions = {0};
        var prepared = new PreparedMatchRuntime(runtime, new AcousticRuntime(null, net.methanium.veiled.acoustic.AcousticTestGrid.topology(
            new net.methanium.veiled.acoustic.AcousticGrid(0, 0, 0, 0, 0, 0))),
            new RuntimePositionPlan(Map.of()));
        pending.prepare(worlds(runtime, preparation), null, () -> false, Runnable::run, result -> {
            assertSame(prepared, result);
            constructions[0]++;
            return null;
        });
        assertEquals(0, constructions[0]);
        assertFalse(pending.ready().isDone());
        preparation.complete(prepared);
        pending.ready().join();
        assertEquals(1, constructions[0]);
    }
    @Test void cancellationAfterPreparationPreventsSessionConstruction() {
        var runtime = new RuntimeMap(null, "cancelled", null, WorldPurpose.MATCH);
        var pending = new MatchStartupCoordinator.PendingMatchStart(MatchId.create());
        var preparation = new CompletableFuture<PreparedMatchRuntime>();
        boolean[] cancelled = {false};
        pending.prepare(worlds(runtime, preparation), null, () -> cancelled[0], Runnable::run, ignored -> {
            fail("Cancelled startup constructed a session"); return null;
        });
        cancelled[0] = true;
        preparation.complete(new PreparedMatchRuntime(runtime, new AcousticRuntime(null, net.methanium.veiled.acoustic.AcousticTestGrid.topology(
            new net.methanium.veiled.acoustic.AcousticGrid(0, 0, 0, 0, 0, 0))),
            new RuntimePositionPlan(Map.of())));
        pending.ready().join();
        assertSame(runtime, pending.runtime());
        assertNull(pending.session());
    }
}
