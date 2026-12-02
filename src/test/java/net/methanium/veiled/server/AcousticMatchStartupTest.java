package net.methanium.veiled.server;

import net.methanium.veiled.game.session.state.*;

import static org.junit.jupiter.api.Assertions.*;
import java.lang.reflect.Proxy;
import java.util.Map;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.atomic.AtomicReference;
import java.util.function.Consumer;
import org.junit.jupiter.api.Test;
import net.methanium.veiled.game.session.state.MatchId;
import net.methanium.veiled.map.runtime.RuntimeMap;
import net.methanium.veiled.infrastructure.world.WorldHost;
import net.methanium.veiled.infrastructure.world.WorldPurpose;
import net.methanium.veiled.infrastructure.world.api.RuntimeCreation;
import net.methanium.veiled.infrastructure.world.preparation.MatchPreparationProgress;
import net.methanium.veiled.infrastructure.world.preparation.MatchPreparationStage;
import net.methanium.veiled.infrastructure.world.preparation.PreparedMatchRuntime;
import net.methanium.veiled.position.RuntimePositionPlan;
import net.methanium.veiled.infrastructure.acoustic.runtime.AcousticRuntime;

class AcousticMatchStartupTest {
    @Test void advancingPortalWorkRefreshesTheClockButReadinessAcknowledgementsDoNot() {
        var clock = new java.util.concurrent.atomic.AtomicLong();
        var pending = new MatchStartupCoordinator.PendingMatchStart(MatchId.create(), null, 0, clock::get);
        pending.updateProgress(new MatchPreparationProgress(MatchPreparationStage.VALIDATING_PORTALS, 1, 3,
            "portal-preparation"), 0);
        clock.set(750_000_000L);
        pending.updateProgress(new MatchPreparationProgress(MatchPreparationStage.VALIDATING_PORTALS, 2, 3,
            "portal-preparation"), 1);
        clock.set(1_000_000_000L);
        assertFalse(pending.timedOut(1000));
        clock.set(1_750_000_000L);
        pending.updateProgress(new MatchPreparationProgress(MatchPreparationStage.VALIDATING_PORTALS, 2, 3,
            "portal-preparation"), 2);
        assertTrue(pending.timedOut(1000));

        pending.updateProgress(new MatchPreparationProgress(MatchPreparationStage.WAITING_FOR_CLIENTS, 0, 3, ""), 3);
        clock.set(2_500_000_000L);
        pending.updateProgress(new MatchPreparationProgress(MatchPreparationStage.WAITING_FOR_CLIENTS, 1, 3, ""), 4);
        clock.set(2_750_000_000L);
        pending.updateProgress(new MatchPreparationProgress(MatchPreparationStage.WAITING_FOR_CLIENTS, 1, 3, ""), 5);
        assertTrue(pending.timedOut(1000));
    }

    @Test void drainsOnlyTheLatestProgressAndIgnoresReportsFromAnEarlierStage() {
        var fixture = pendingFixture("progress");
        var reports = new AtomicReference<Consumer<MatchPreparationProgress>>();
        fixture.pending().prepare(worlds(fixture.runtime(), fixture.preparation(), reports), null,
            () -> false, Runnable::run, ignored -> null);

        for (int completed = 1; completed <= 100; completed++) {
            reports.get().accept(new MatchPreparationProgress(MatchPreparationStage.LOADING_CHUNKS, completed, 100, ""));
        }
        assertEquals(0, fixture.pending().progress().completed());
        fixture.pending().drainProgress(1);
        assertEquals(100, fixture.pending().progress().completed());

        reports.get().accept(MatchPreparationProgress.stage(MatchPreparationStage.LOADING_ACOUSTICS));
        reports.get().accept(MatchPreparationProgress.stage(MatchPreparationStage.LOADING_CHUNKS));
        fixture.pending().drainProgress(2);
        assertEquals(MatchPreparationStage.LOADING_ACOUSTICS, fixture.pending().progress().stage());
    }

    @Test void preparationStallUsesMonotonicTimeAndAdvancingCompletedWork() {
        var clock = new java.util.concurrent.atomic.AtomicLong(100);
        var pending = new MatchStartupCoordinator.PendingMatchStart(MatchId.create(), null, 0, clock::get);
        pending.updateProgress(net.methanium.veiled.infrastructure.world.preparation.MatchPreparationProgress.stage(
            net.methanium.veiled.infrastructure.world.preparation.MatchPreparationStage.LOADING_CHUNKS), Long.MAX_VALUE);
        assertFalse(pending.timedOut(1000));
        clock.addAndGet(1_000_000_000L);
        assertTrue(pending.timedOut(1000));
        pending.updateProgress(new net.methanium.veiled.infrastructure.world.preparation.MatchPreparationProgress(
            net.methanium.veiled.infrastructure.world.preparation.MatchPreparationStage.LOADING_CHUNKS, 1, 10, ""), 1);
        assertFalse(pending.timedOut(1000));
        clock.addAndGet(1_000_000_000L);
        pending.updateProgress(new net.methanium.veiled.infrastructure.world.preparation.MatchPreparationProgress(
            net.methanium.veiled.infrastructure.world.preparation.MatchPreparationStage.LOADING_CHUNKS, 1, 10, "heartbeat"), 2);
        assertTrue(pending.timedOut(1000));
        pending.updateProgress(net.methanium.veiled.infrastructure.world.preparation.MatchPreparationProgress.stage(
            net.methanium.veiled.infrastructure.world.preparation.MatchPreparationStage.LOADING_ACOUSTICS), 1);
        assertFalse(pending.timedOut(1000));
    }
    @Test void runtimeProgressSeparatesUnitsAndQueueDelayFromInactivity() {
        var clock = new java.util.concurrent.atomic.AtomicLong();
        var pending = new MatchStartupCoordinator.PendingMatchStart(MatchId.create(), null, 0, clock::get);
        var state = net.methanium.veiled.infrastructure.world.storage.IoProgress.State.QUEUED;
        var unit = net.methanium.veiled.infrastructure.world.storage.IoProgress.Unit.NONE;
        pending.updateProgress(MatchPreparationProgress.creation(
            new net.methanium.veiled.infrastructure.world.storage.IoProgress("runtime", unit, 0, 0, state)), 0);
        clock.set(10_000_000_000L);
        assertFalse(pending.timedOut(1000));
        state = net.methanium.veiled.infrastructure.world.storage.IoProgress.State.RUNNING;
        pending.updateProgress(MatchPreparationProgress.creation(
            new net.methanium.veiled.infrastructure.world.storage.IoProgress("runtime", unit, 0, 0, state)), 0);
        clock.addAndGet(900_000_000L);
        pending.updateProgress(MatchPreparationProgress.creation(new net.methanium.veiled.infrastructure.world.storage.IoProgress(
            "copy", net.methanium.veiled.infrastructure.world.storage.IoProgress.Unit.BYTES, 65_536, 0, state)), 0);
        clock.addAndGet(900_000_000L);
        pending.updateProgress(MatchPreparationProgress.creation(new net.methanium.veiled.infrastructure.world.storage.IoProgress(
            "verify", net.methanium.veiled.infrastructure.world.storage.IoProgress.Unit.BLOCKS, 1, 0, state)), 0);
        assertFalse(pending.timedOut(1000));
        clock.addAndGet(1_000_000_000L);
        pending.updateProgress(MatchPreparationProgress.creation(new net.methanium.veiled.infrastructure.world.storage.IoProgress(
            "verify", net.methanium.veiled.infrastructure.world.storage.IoProgress.Unit.BLOCKS, 1, 0, state)), 0);
        assertTrue(pending.timedOut(1000));
    }

    private static WorldHost worlds(RuntimeMap runtime, CompletableFuture<PreparedMatchRuntime> preparation) {
        return worlds(runtime, preparation, new AtomicReference<>());
    }

    private static WorldHost worlds(RuntimeMap runtime, CompletableFuture<PreparedMatchRuntime> preparation,
            AtomicReference<Consumer<MatchPreparationProgress>> reports) {
        return worlds(new RuntimeCreation() {
            public String runtimeId() { return runtime.runtimeId(); }
            public CompletableFuture<RuntimeMap> result() { return CompletableFuture.completedFuture(runtime); }
            public RuntimeMap take() { return runtime; }
            public void cancel() { fail("Unexpected cancellation before handoff"); }
            public CompletableFuture<Void> workersFinished() { return CompletableFuture.completedFuture(null); }
            public CompletableFuture<Void> quiesced() { return CompletableFuture.completedFuture(null); }
            public CompletableFuture<Void> settled() { return CompletableFuture.completedFuture(null); }
        }, preparation, reports);
    }

    @SuppressWarnings("unchecked")
    private static WorldHost worlds(RuntimeCreation creation, CompletableFuture<PreparedMatchRuntime> preparation,
            AtomicReference<Consumer<MatchPreparationProgress>> reports) {
        return (WorldHost) Proxy.newProxyInstance(WorldHost.class.getClassLoader(), new Class<?>[]{WorldHost.class},
            (proxy, method, arguments) -> switch (method.getName()) {
                case "openMatchWorld" -> creation;
                case "prepareMatchWorld" -> {
                    reports.set((Consumer<MatchPreparationProgress>) arguments[1]);
                    yield preparation;
                }
                default -> throw new UnsupportedOperationException(method.getName());
            });
    }

    @Test void cancellingAnOfferedRuntimeBeforeHandoffLeavesItWithTheCreationOwner() {
        var fixture = pendingFixture("cancelled-before-claim");
        var queued = new java.util.ArrayDeque<Runnable>();
        var cancelled = new java.util.concurrent.atomic.AtomicBoolean();
        var done = CompletableFuture.<Void>completedFuture(null);
        var creation = new RuntimeCreation() {
            public String runtimeId() { return fixture.runtime().runtimeId(); }
            public CompletableFuture<RuntimeMap> result() { return CompletableFuture.completedFuture(fixture.runtime()); }
            public RuntimeMap take() { return fail("Cancelled startup claimed the offered runtime"); }
            public void cancel() { assertTrue(cancelled.compareAndSet(false, true)); }
            public CompletableFuture<Void> workersFinished() { return done; }
            public CompletableFuture<Void> quiesced() { return done; }
            public CompletableFuture<Void> settled() { return done; }
        };
        var reports = new AtomicReference<Consumer<MatchPreparationProgress>>();
        fixture.pending().prepare(worlds(creation, fixture.preparation(), reports), null, () -> true, queued::add,
            prepared -> fail("Cancelled startup began constructing a session"));
        while (!queued.isEmpty()) queued.removeFirst().run();
        fixture.pending().ready().join();

        assertTrue(cancelled.get());
        assertNull(fixture.pending().runtime());
        assertNull(reports.get());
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
