package net.methanium.veiled.infrastructure.world.preparation;

import java.util.EnumSet;
import java.util.List;
import java.util.Set;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;
import net.methanium.veiled.infrastructure.world.storage.IoCancellation;
import net.methanium.veiled.infrastructure.world.worker.WorldIoExecutor;

class PagedChunkSourceTest {
    private static final ChunkPlanIdentity IDENTITY = new ChunkPlanIdentity("runtime", 2);

    private static void workerBarrier(WorldIoExecutor workers) throws Exception {
        workers.supply(() -> null).get(5, TimeUnit.SECONDS);
    }

    private static void advance(PagedChunkSource source, WorldIoExecutor workers) throws Exception {
        workerBarrier(workers);
        source.tick();
    }

    @Test void pendingAndEmptyPagesAreNotExhaustionAndAdmissionStaysBounded() throws Exception {
        try (var workers = new WorldIoExecutor("Chunk-Source-Test", 8)) {
            int[] reads = {0};
            boolean[] closed = {false};
            var reader = new ChunkPlanReader() {
                @Override public ChunkPlanPage next(int candidates, int results, IoCancellation cancellation) {
                    int ordinal = reads[0]++;
                    return switch (ordinal) {
                        case 0 -> new ChunkPlanPage(IDENTITY, ordinal, PlanAvailability.PENDING, List.of(), 0, Set.of());
                        case 1 -> new ChunkPlanPage(IDENTITY, ordinal, PlanAvailability.PAGE, List.of(), candidates, Set.of());
                        case 2 -> new ChunkPlanPage(IDENTITY, ordinal, PlanAvailability.PAGE,
                            List.of(new PlannedChunk(1, ChunkPriority.INITIAL), new PlannedChunk(2, ChunkPriority.INITIAL)),
                            2, Set.of());
                        default -> new ChunkPlanPage(IDENTITY, ordinal, PlanAvailability.EXHAUSTED,
                            List.of(), 0, EnumSet.allOf(ChunkPriority.class));
                    };
                }
                @Override public void close() { closed[0] = true; }
            };
            var source = new PagedChunkSource(IDENTITY, reader, workers, 4, 2, ignored -> {});
            source.tick();
            for (int emptyPage = 0; emptyPage < 2; emptyPage++) {
                advance(source, workers);
                assertNull(source.poll());
                assertFalse(source.exhausted());
            }
            advance(source, workers);
            assertEquals(1L, source.poll());
            for (int i = 0; i < 100; i++) source.tick();
            assertEquals(3, reads[0], "An unconsumed page prevents more read submissions");
            assertEquals(2L, source.poll());
            source.tick();
            advance(source, workers);
            workerBarrier(workers);
            assertTrue(source.exhausted());
            assertTrue(source.settled());
            assertTrue(closed[0]);
        }
    }

    @Test void staleGenerationsAreRejectedBeforeAdoption() throws Exception {
        try (var workers = new WorldIoExecutor("Chunk-Stale-Test", 8)) {
            var reader = new ChunkPlanReader() {
                @Override public ChunkPlanPage next(int candidates, int results, IoCancellation cancellation) {
                    return new ChunkPlanPage(new ChunkPlanIdentity("runtime", 1), 0, PlanAvailability.PAGE,
                        List.of(new PlannedChunk(1, ChunkPriority.INITIAL)), 1, Set.of());
                }
                @Override public void close() {}
            };
            var source = new PagedChunkSource(IDENTITY, reader, workers, 4, 2, ignored -> fail("Stale adoption"));
            source.tick();
            workerBarrier(workers);
            assertThrows(IllegalStateException.class, source::tick);
            assertNull(source.poll());
            source.cancel();
            source.tick();
            workerBarrier(workers);
            assertTrue(source.settled(), "Stale page reader has closed");
        }
    }

    @Test void cancellationWaitsForActualReaderExitBeforeClosingIt() throws Exception {
        try (var workers = new WorldIoExecutor("Chunk-Cancel-Test", 8)) {
            var entered = new CountDownLatch(1);
            var exit = new CountDownLatch(1);
            var closed = new CompletableFuture<Void>();
            var reader = new ChunkPlanReader() {
                @Override public ChunkPlanPage next(int candidates, int results, IoCancellation cancellation) {
                    entered.countDown();
                    try { assertTrue(exit.await(5, TimeUnit.SECONDS)); }
                    catch (InterruptedException failure) { throw new AssertionError(failure); }
                    cancellation.check();
                    throw new AssertionError("Cancelled reader returned work");
                }
                @Override public void close() { closed.complete(null); }
            };
            var source = new PagedChunkSource(IDENTITY, reader, workers, 4, 2, ignored -> fail("Cancelled adoption"));
            source.tick();
            try {
                assertTrue(entered.await(5, TimeUnit.SECONDS));
                source.cancel();
                assertFalse(source.settled());
                assertFalse(closed.isDone());
            } finally { exit.countDown(); }
            advance(source, workers);
            workerBarrier(workers);
            assertTrue(source.settled());
            assertTrue(closed.isDone());
        }
    }
}
