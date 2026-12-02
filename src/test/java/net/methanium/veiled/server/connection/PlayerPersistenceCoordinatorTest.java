package net.methanium.veiled.server.connection;

import static net.methanium.veiled.server.connection.PlayerPersistenceCoordinator.SavePurpose.RELEASE;
import static net.methanium.veiled.server.connection.PlayerPersistenceCoordinator.SavePurpose.VANILLA;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.IOException;
import java.nio.file.Path;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.NbtAccounter;
import net.minecraft.nbt.NbtIo;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

class PlayerPersistenceCoordinatorTest {
    @Test
    void pendingReadUsesNewestCopyAndOnlySerializesTheSameUuid() throws Exception {
        var id = UUID.randomUUID();
        var blocked = new CountDownLatch(1);
        var unblock = new CountDownLatch(1);
        var writes = new CopyOnWriteArrayList<Integer>();
        var coordinator = new PlayerPersistenceCoordinator(data -> {
            int number = number(data);
            if (number == 1) {
                blocked.countDown();
                await(unblock);
            }
            writes.add(number);
        });

        try {
            var checkpoint = coordinator.submit(tag(id, 1), 1, RELEASE).orElseThrow();
            assertTrue(blocked.await(5, TimeUnit.SECONDS));
            var checkpointWait = checkpoint.committed().toCompletableFuture();
            assertTrue(checkpointWait.cancel(false));

            var autosave = coordinator.submit(tag(id, 2), 1, VANILLA).orElseThrow();
            var reconnectSave = coordinator.submit(tag(id, 3), 2, VANILLA).orElseThrow();
            var otherPlayer = coordinator.submit(tag(UUID.randomUUID(), 4), 3, VANILLA).orElseThrow();
            otherPlayer.committed().toCompletableFuture().get(5, TimeUnit.SECONDS);
            assertEquals(List.of(4), writes);
            assertFalse(checkpoint.workerFinished().toCompletableFuture().isDone());
            assertTrue(autosave.committed().toCompletableFuture().isCompletedExceptionally());

            var reconnectLoad = coordinator.latestForLoad(id).orElseThrow().copyForLoad();
            assertEquals(3, reconnectLoad.getInt("number").orElseThrow());
            reconnectLoad.putInt("number", 99);
            assertEquals(3, number(coordinator.latestForLoad(id).orElseThrow()));
            assertTrue(checkpoint.identity().saveSequence() < reconnectSave.identity().saveSequence());

            var drained = coordinator.drain().toCompletableFuture();
            assertFalse(drained.isDone());
            unblock.countDown();
            drained.get(5, TimeUnit.SECONDS);
            assertEquals(List.of(4, 1, 3), writes);
            assertTrue(coordinator.latestForLoad(id).isEmpty());
        } finally {
            unblock.countDown();
            coordinator.drain();
        }
    }

    @Test
    void requiredFailureRetainsOriginalSnapshotAheadOfNewConnectionWrites() throws Exception {
        var id = UUID.randomUUID();
        var fail = new AtomicBoolean(true);
        var writes = new CopyOnWriteArrayList<Integer>();
        var coordinator = new PlayerPersistenceCoordinator(data -> {
            int number = number(data);
            if (number == 1 && fail.getAndSet(false)) throw new IOException("Replacement failed");
            writes.add(number);
        });

        try {
            var original = coordinator.submit(tag(id, 1), 1, RELEASE).orElseThrow();
            original.workerFinished().toCompletableFuture().get(5, TimeUnit.SECONDS);
            assertThrows(ExecutionException.class, () -> original.committed().toCompletableFuture().get(5, TimeUnit.SECONDS));
            var newer = coordinator.submit(tag(id, 2), 2, VANILLA).orElseThrow();
            assertFalse(newer.workerFinished().toCompletableFuture().isDone());
            assertEquals(2, number(coordinator.latestForLoad(id).orElseThrow()));

            var retry = coordinator.retry(original);
            assertEquals(original.identity(), retry.identity());
            retry.committed().toCompletableFuture().get(5, TimeUnit.SECONDS);
            newer.committed().toCompletableFuture().get(5, TimeUnit.SECONDS);
            assertEquals(List.of(1, 2), writes);
        } finally {
            coordinator.drain().toCompletableFuture().get(5, TimeUnit.SECONDS);
        }
    }

    @Test
    void shutdownKeepsTheFailedObligationUntilRetrySettles() throws Exception {
        var id = UUID.randomUUID();
        var fail = new AtomicBoolean(true);
        var coordinator = new PlayerPersistenceCoordinator(data -> {
            if (fail.get()) throw new IOException("Write failed");
        });
        var original = coordinator.submit(tag(id, 1), 1, RELEASE).orElseThrow();
        original.workerFinished().toCompletableFuture().get(5, TimeUnit.SECONDS);

        var settled = coordinator.drain().toCompletableFuture();
        assertFalse(settled.isDone());
        assertEquals(List.of(original.identity()), coordinator.status().failedWrites());
        assertEquals(1, number(coordinator.latestForLoad(id).orElseThrow()));

        fail.set(false);
        settled.get(5, TimeUnit.SECONDS);
        assertEquals(PlayerPersistenceCoordinator.Phase.SETTLED, coordinator.status().phase());
    }

    @Test
    void reconnectSealsStaleCapturesAndKeepsTheAdmittedFinalBehindTheCheckpoint() throws Exception {
        var id = UUID.randomUUID();
        var checkpointStarted = new CountDownLatch(1);
        var checkpointMayFinish = new CountDownLatch(1);
        var writes = new CopyOnWriteArrayList<Integer>();
        var coordinator = new PlayerPersistenceCoordinator(data -> {
            if (number(data) == 1) {
                checkpointStarted.countDown();
                await(checkpointMayFinish);
            }
            writes.add(number(data));
        });
        var first = coordinator.tryReserve(id, 1, 1).orElseThrow();
        assertTrue(coordinator.claimCapture(first));
        var replacement = coordinator.tryReserve(id, 2, 1).orElseThrow();

        try {
            assertFalse(coordinator.claimCapture(replacement));
            coordinator.submit(tag(id, 1), 1, RELEASE).orElseThrow();
            assertTrue(checkpointStarted.await(5, TimeUnit.SECONDS));
            var finalSave = coordinator.submitFinal(first, tag(id, 2));
            coordinator.sealCapture(first);
            assertTrue(coordinator.claimCapture(replacement));
            assertEquals(2, number(coordinator.latestForLoad(id).orElseThrow()));
            assertThrows(IllegalStateException.class, () -> coordinator.submitFinal(first, tag(id, 99)));

            coordinator.closeAdmission();
            assertTrue(coordinator.tryReserve(UUID.randomUUID(), 3, 1).isEmpty());
            coordinator.submitFinal(replacement, tag(id, 3));
            coordinator.sealCapture(replacement);
            assertTrue(finalSave.committed().toCompletableFuture().isCompletedExceptionally());
        } finally {
            coordinator.sealCapture(first);
            coordinator.sealCapture(replacement);
            checkpointMayFinish.countDown();
        }
        coordinator.drain().toCompletableFuture().get(5, TimeUnit.SECONDS);
        assertEquals(List.of(1, 3), writes);
    }

    @Test
    void reservedFinalSnapshotsRemainOwnedWhenTheirBytesCloseNewAdmission() throws Exception {
        var id = UUID.randomUUID();
        var otherId = UUID.randomUUID();
        var writerStarted = new CountDownLatch(1);
        var unblock = new CountDownLatch(1);
        var coordinator = new PlayerPersistenceCoordinator(data -> {
            writerStarted.countDown();
            await(unblock);
        }, 1, 128, 0, 1);
        var first = coordinator.tryReserve(id, 1, 2).orElseThrow();
        var second = coordinator.tryReserve(otherId, 2, 2).orElseThrow();
        assertTrue(coordinator.claimCapture(first));
        assertTrue(coordinator.claimCapture(second));

        try {
            assertTrue(coordinator.tryReserve(UUID.randomUUID(), 3, 2).isEmpty());
            coordinator.submitFinal(first, tag(id, 1));
            assertTrue(writerStarted.await(5, TimeUnit.SECONDS));
            assertTrue(coordinator.tryReserve(UUID.randomUUID(), 3, 3).isEmpty());
            coordinator.submitFinal(second, tag(otherId, 2));
            assertEquals(2, number(coordinator.latestForLoad(otherId).orElseThrow()));
        } finally {
            coordinator.sealCapture(first);
            coordinator.sealCapture(second);
            unblock.countDown();
        }
        coordinator.drain().toCompletableFuture().get(5, TimeUnit.SECONDS);
    }

    @Test
    void minecraftWriterKeepsThePreviousPlayerFileAsBackup(@TempDir Path directory) throws Exception {
        var id = UUID.randomUUID();
        var coordinator = MinecraftPlayerDataFiles.coordinator(directory);
        coordinator.submit(tag(id, 1), 1, RELEASE).orElseThrow().committed().toCompletableFuture().get(5, TimeUnit.SECONDS);
        coordinator.submit(tag(id, 2), 2, VANILLA).orElseThrow().committed().toCompletableFuture().get(5, TimeUnit.SECONDS);
        coordinator.drain().toCompletableFuture().get(5, TimeUnit.SECONDS);

        var current = NbtIo.readCompressed(directory.resolve(id + ".dat"), NbtAccounter.unlimitedHeap());
        var backup = NbtIo.readCompressed(directory.resolve(id + ".dat_old"), NbtAccounter.unlimitedHeap());
        assertEquals(2, current.getInt("number").orElseThrow());
        assertEquals(1, backup.getInt("number").orElseThrow());
    }

    private static int number(DetachedPlayerTag data) {
        return data.copyForLoad().getInt("number").orElseThrow();
    }

    private static DetachedPlayerTag tag(UUID id, int number) {
        var nbt = new CompoundTag();
        nbt.putInt("number", number);
        var detached = new DetachedPlayerTag(id, nbt);
        nbt.putInt("number", -1);
        return detached;
    }

    private static void await(CountDownLatch latch) throws IOException {
        try {
            if (!latch.await(5, TimeUnit.SECONDS)) throw new IOException("Test writer was not released");
        } catch (InterruptedException interrupted) {
            Thread.currentThread().interrupt();
            throw new IOException(interrupted);
        }
    }
}
