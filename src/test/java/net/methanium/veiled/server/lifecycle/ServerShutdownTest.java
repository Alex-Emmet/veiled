package net.methanium.veiled.server.lifecycle;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.junit.jupiter.api.Assertions.fail;

import java.time.Duration;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayDeque;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.atomic.AtomicLong;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import net.methanium.veiled.infrastructure.world.worker.WorldIoExecutor;
import net.methanium.veiled.server.connection.DetachedPlayerTag;
import net.methanium.veiled.server.connection.MinecraftPlayerDataFiles;
import net.methanium.veiled.server.connection.PlayerPersistenceCoordinator.SavePurpose;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.util.DirectoryLock;
import net.minecraft.world.level.storage.LevelStorageSource;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

class ServerShutdownTest {
    @Test
    void mappedPrimaryStorageReleasesTheCanonicalLock(@TempDir Path root) throws Exception {
        var directory = Files.createDirectories(root.resolve("save"));
        Files.createSymbolicLink(root.resolve("alias"), directory);
        var storage = LevelStorageSource.createDefault(root);
        try (var access = storage.createAccess("alias")) {
            var path = ServerStopOperation.primarySavePath(access);
            assertEquals(directory.toRealPath(), path);
            var tasks = new ArrayDeque<Runnable>();
            var release = new PrimarySaveRelease(path, MinecraftPrimarySaveRelease.forStorage(access),
                (attempt, delay, unit) -> tasks.add(attempt));
            var dependency = new CompletableFuture<Void>();
            release.start(dependency);
            assertTrue(tasks.isEmpty());
            assertFalse(release.settled().isDone());

            dependency.complete(null);
            tasks.remove().run();
            release.settled().get(2, TimeUnit.SECONDS);
            assertFalse(DirectoryLock.isLocked(directory));
            try (var reopened = storage.createAccess("save")) {
                assertEquals(path, ServerStopOperation.primarySavePath(reopened));
            }
        }
    }

    @Test
    void detachedStorageCanRemainOwnedAfterOwnerThreadSettlement() {
        var owner = DrainOutcome.settled("live worlds");
        var save = DrainOutcome.retained("save", "Waiting for writer return");
        var report = new ServerShutdown.Report(java.util.List.of(owner), java.util.List.of(save));

        assertEquals(java.util.List.of(owner), report.ownerThread());
        assertEquals(java.util.List.of(save), report.detachedStorage());
        assertFalse(report.isSettled());
    }

    @Test
    void progressesRetainedActionsWithoutRepeatingSettledActions() {
        var shutdown = new ServerShutdown();
        var admissions = new AtomicInteger();
        var drains = new AtomicInteger();
        for (int pass = 0; pass < 3; pass++) {
            var admission = shutdown.run("admission", admissions::incrementAndGet);
            shutdown.drain("storage", () -> drains.incrementAndGet() == 1
                ? DrainOutcome.retained("storage", "Worker still running")
                : DrainOutcome.settled("storage"), admission);
        }

        assertEquals(1, admissions.get());
        assertEquals(2, drains.get());
        assertTrue(shutdown.report().isSettled());
    }

    @Test
    void retainedOwnersGateDependentReleaseAndIndependentCleanupContinues() {
        var cleanup = new ServerShutdown();
        var clock = new AtomicLong();
        var deadline = ShutdownDeadline.after(Duration.ofNanos(10), clock::get);

        clock.set(9);
        assertFalse(deadline.expired());
        var tutorial = cleanup.drain("tutorial storage", () -> DrainOutcome.settled("tutorial storage"));
        clock.incrementAndGet();
        assertTrue(deadline.expired());
        var lobby = cleanup.drain("lobby", () -> {
            assertFalse(deadline.await(null, () -> false));
            return DrainOutcome.retained("lobby", "writer pending");
        });
        var worlds = cleanup.drain("world host", () -> fail("World release ran despite retained lobby"), tutorial, lobby);
        var installer = cleanup.drain("installer", () -> fail("Installer release ran despite retained worlds"), worlds);
        var voice = cleanup.run("voice", () -> {});
        var lan = cleanup.run("LAN advertisement", () -> {});

        assertEquals(DrainOutcome.State.RETAINED_PENDING, worlds.state());
        assertEquals(DrainOutcome.State.RETAINED_PENDING, installer.state());
        assertTrue(voice.isSettled());
        assertTrue(lan.isSettled());
        assertFalse(cleanup.report().isSettled());
    }

    @Test
    void detachedApprovalWriterKeepsProfileOwnershipAfterDeadline() throws Exception {
        var writerEntered = new CountDownLatch(1);
        var releaseWriter = new CountDownLatch(1);
        var profileReleased = new AtomicBoolean();
        try (var writer = new WorldIoExecutor("approved-player-shutdown-fixture", 1)) {
            writer.run(() -> {
                writerEntered.countDown();
                releaseWriter.await();
            });
            assertTrue(writerEntered.await(2, TimeUnit.SECONDS));
            var stopped = new DetachedStorageDrain("approved-player storage", writer.drain());
            var profile = DetachedStorageDrain.releaseAfter("hosted profile", stopped.settled(), () -> profileReleased.set(true));
            var expired = new ShutdownDeadline(0, () -> 0);

            assertFalse(expired.await(null, stopped.settled()::isDone));
            assertFalse(profileReleased.get());
            assertFalse(writer.submit(() -> fail("Late approval write ran")).admitted());
            assertFalse(writer.drain().isDone());

            releaseWriter.countDown();
            profile.settled().get(2, TimeUnit.SECONDS);
            assertTrue(profileReleased.get());
        } finally {
            releaseWriter.countDown();
        }
    }

    @Test
    void failedPlayerCheckpointKeepsSaveOwnership(@TempDir Path directory) throws Exception {
        var playerDirectory = directory.resolve("missing-playerdata");
        var persistence = MinecraftPlayerDataFiles.coordinator(playerDirectory);
        var id = UUID.randomUUID();
        var checkpoint = persistence.submit(new DetachedPlayerTag(id, new CompoundTag()), 1, SavePurpose.RELEASE).orElseThrow();
        var playerData = new DetachedStorageDrain("player data", persistence.drain().toCompletableFuture());
        var released = new AtomicBoolean();
        var save = DetachedStorageDrain.releaseAfter("save", playerData.settled(), () -> released.set(true));

        checkpoint.workerFinished().toCompletableFuture().get(5, TimeUnit.SECONDS);
        assertTrue(checkpoint.committed().toCompletableFuture().isCompletedExceptionally());
        assertFalse(save.settled().isDone());
        assertFalse(released.get());
        assertTrue(persistence.latestForLoad(id).isPresent());

        Files.createDirectory(playerDirectory);
        save.settled().get(5, TimeUnit.SECONDS);
        assertTrue(released.get());
        assertTrue(Files.isRegularFile(playerDirectory.resolve(id + ".dat")));
    }
}
