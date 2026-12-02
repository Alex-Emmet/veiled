package net.methanium.veiled.infrastructure.world.runtime;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.LinkedBlockingQueue;
import java.util.concurrent.TimeUnit;
import net.methanium.veiled.infrastructure.world.WorldState;
import net.methanium.veiled.infrastructure.world.template.WorldTemplateStore;
import net.methanium.veiled.infrastructure.world.worker.WorldIoExecutor;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

final class RuntimeTemplateAvailabilityTest {
    @TempDir Path root;

    @Test void invalidationDiscardsACompletedProbeBeforeOwnerAdoption() throws Exception {
        var store = template();
        var deliveries = new LinkedBlockingQueue<Runnable>();
        try (var io = new WorldIoExecutor("template-probe-test", 4)) {
            var availability = new RuntimeTemplateAvailability(store, io, stem -> {
                throw new AssertionError("Stale stem reached owner adoption");
            }, CompletableFuture.completedFuture(null), deliveries::add, () -> 0);
            take(deliveries).run();

            var original = availability.ready("map", 1, false);
            var stale = take(deliveries);
            assertFalse(original.isDone());
            availability.invalidate("map");
            store.delete("map", 1);
            assertEquals(WorldState.PENDING, original.join());

            var replacement = availability.ready("map", 1, false);
            stale.run();
            take(deliveries).run();
            assertEquals(WorldState.UNAVAILABLE, replacement.join());
            assertEquals(WorldState.UNAVAILABLE, availability.state("map", 1, false));
        }
    }

    @Test void cancellingAWaiterKeepsTheSharedProbeAndChecksTheStemOnOwner() throws Exception {
        var store = template();
        var deliveries = new LinkedBlockingQueue<Runnable>();
        var owner = Thread.currentThread();
        try (var io = new WorldIoExecutor("template-probe-test", 4)) {
            var availability = new RuntimeTemplateAvailability(store, io, stem -> {
                assertSame(owner, Thread.currentThread());
                return stem.equals("minecraft:overworld");
            }, CompletableFuture.completedFuture(null), deliveries::add, () -> 0);
            take(deliveries).run();

            var cancelled = availability.ready("map", 1, false);
            assertTrue(cancelled.cancel(false));
            var finished = availability.ready("map", 1, false);
            take(deliveries).run();
            assertEquals(WorldState.AVAILABLE, finished.join());
        }
    }

    private WorldTemplateStore template() throws Exception {
        var region = Files.createDirectories(root.resolve("source/region"));
        Files.write(region.resolve("r.0.0.mca"), new byte[8192]);
        var store = new WorldTemplateStore(root.resolve("templates"));
        store.publish("map", 1, region.getParent(), "minecraft:overworld");
        return store;
    }

    private static Runnable take(LinkedBlockingQueue<Runnable> deliveries) throws InterruptedException {
        var task = deliveries.poll(10, TimeUnit.SECONDS);
        assertNotNull(task, "Template worker did not return");
        return task;
    }
}
