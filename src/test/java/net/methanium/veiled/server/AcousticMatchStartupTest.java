package net.methanium.veiled.server;

import net.methanium.veiled.game.session.state.*;

import static org.junit.jupiter.api.Assertions.*;
import java.lang.reflect.Proxy;
import java.util.Map;
import java.util.concurrent.CompletableFuture;
import org.junit.jupiter.api.Test;
import net.methanium.veiled.game.session.state.MatchId;
import net.methanium.veiled.map.runtime.RuntimeMap;
import net.methanium.veiled.infrastructure.world.WorldHost;
import net.methanium.veiled.infrastructure.world.WorldPurpose;
import net.methanium.veiled.infrastructure.world.preparation.PreparedMatchRuntime;
import net.methanium.veiled.position.RuntimePositionPlan;
import net.methanium.veiled.infrastructure.acoustic.runtime.AcousticRuntime;

class AcousticMatchStartupTest {
    @Test void preparationTimeoutUsesMonotonicWallClockInsteadOfTicks() {
        var clock = new java.util.concurrent.atomic.AtomicLong(100);
        var pending = new MatchStartupCoordinator.PendingMatchStart(MatchId.create(), null, 0, clock::get);
        pending.updateProgress(net.methanium.veiled.infrastructure.world.preparation.MatchPreparationProgress.stage(
            net.methanium.veiled.infrastructure.world.preparation.MatchPreparationStage.LOADING_CHUNKS), Long.MAX_VALUE);
        assertFalse(pending.timedOut(1000));
        clock.addAndGet(1_000_000_000L);
        assertTrue(pending.timedOut(1000));
        pending.updateProgress(new net.methanium.veiled.infrastructure.world.preparation.MatchPreparationProgress(
            net.methanium.veiled.infrastructure.world.preparation.MatchPreparationStage.LOADING_CHUNKS, 1, 10, ""), 1);
        assertTrue(pending.timedOut(1000), "Progress within a stage must not reset its deadline");
        pending.updateProgress(net.methanium.veiled.infrastructure.world.preparation.MatchPreparationProgress.stage(
            net.methanium.veiled.infrastructure.world.preparation.MatchPreparationStage.LOADING_ACOUSTICS), 1);
        assertFalse(pending.timedOut(1000));
    }
    private static WorldHost worlds(RuntimeMap runtime, CompletableFuture<PreparedMatchRuntime> preparation) {
        return (WorldHost) Proxy.newProxyInstance(WorldHost.class.getClassLoader(), new Class<?>[]{WorldHost.class},
            (proxy, method, arguments) -> switch (method.getName()) {
                case "createMatchWorldAsync" -> CompletableFuture.completedFuture(runtime);
                case "prepareMatchWorld" -> preparation;
                default -> throw new UnsupportedOperationException(method.getName());
            });
    }
    private record PendingFixture(RuntimeMap runtime, MatchStartupCoordinator.PendingMatchStart pending,
            CompletableFuture<PreparedMatchRuntime> preparation, int[] constructions) {}

    private static PendingFixture pendingFixture(String id) {
        return new PendingFixture(new RuntimeMap(null, id, null, WorldPurpose.MATCH),
            new MatchStartupCoordinator.PendingMatchStart(MatchId.create()), new CompletableFuture<>(), new int[]{0});
    }
    @Test void failedAcousticsNeverConstructASessionAndRetainRuntimeForCleanup() {
        var fixture = pendingFixture("failed");
        var runtime = fixture.runtime();
        var pending = fixture.pending();
        var preparation = fixture.preparation();
        int[] constructions = fixture.constructions();
        pending.prepare(worlds(runtime, preparation), null, () -> false, Runnable::run, prepared -> { constructions[0]++; return null; });
        preparation.completeExceptionally(new IllegalStateException("House has no valid room"));
        assertThrows(java.util.concurrent.CompletionException.class, () -> pending.ready().join());
        assertSame(runtime, pending.runtime());
        assertNull(pending.session());
        assertEquals(0, constructions[0]);
    }
    @Test void sessionFactoryOnlyReceivesCompletedPreparedRuntime() {
        var fixture = pendingFixture("ready");
        var runtime = fixture.runtime();
        var pending = fixture.pending();
        var preparation = fixture.preparation();
        int[] constructions = fixture.constructions();
        var prepared = new PreparedMatchRuntime(runtime, detachedAcoustics(),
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
        preparation.complete(new PreparedMatchRuntime(runtime, detachedAcoustics(),
            new RuntimePositionPlan(Map.of())));
        pending.ready().join();
        assertSame(runtime, pending.runtime());
        assertNull(pending.session());
    }
    private static AcousticRuntime detachedAcoustics() {
        return new AcousticRuntime(null, net.methanium.veiled.infrastructure.acoustic.geometry.AcousticTestGrid.topology(
            new net.methanium.veiled.infrastructure.acoustic.geometry.AcousticGrid(0, 0, 0, 0, 0, 0)),
            net.methanium.veiled.infrastructure.acoustic.runtime.AcousticSearchMode.SYNCHRONOUS_INDEXED, Runnable::run,
            net.methanium.veiled.spatial.SpatialContextId.create(), new net.methanium.veiled.server.spatial.VoiceContributionSink() {
                @Override public void replace(net.methanium.veiled.infrastructure.acoustic.runtime.AcousticVoiceSnapshot snapshot, Map<java.util.UUID, Long> epochs) {
                    fail("Startup model must not publish voice");
                }
                @Override public void close() { fail("Startup model must not release acoustics"); }
            });
    }
}
