package net.methanium.veiled.map.packageio;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.concurrent.CancellationException;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CompletionException;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;
import net.methanium.veiled.hosting.catalogue.archive.PackageArchive;
import net.methanium.veiled.hosting.catalogue.archive.PackageLimits;
import net.methanium.veiled.hosting.catalogue.release.MapCompatibility;
import net.methanium.veiled.hosting.catalogue.release.MapRelease;
import net.methanium.veiled.infrastructure.world.storage.IoCancellation;
import net.methanium.veiled.infrastructure.world.storage.FileTreeOps;
import net.methanium.veiled.map.cartography.model.CartographyReadLease;
import net.methanium.veiled.map.persistence.MapStore;

final class PackageReadOwnershipChecks {
    private PackageReadOwnershipChecks() {}

    static void verifyOuterCleanup(Path root, Path exported, MapRelease release, MapCompatibility expected) throws Exception {
        var archive = exported.resolve(PackageArchive.filename(release));
        verifyValidationBeforePromotion(root.resolve("validation-order"), archive, release, expected);
        verifyRetainedStaging(root.resolve("failed-install"), archive, release, expected);
        verifyRetainedPin(root.resolve("failed-commit"), archive, release, expected, false);
        verifyRetainedPin(root.resolve("failed-repair"), archive, release, expected, true);
        verifyRetriedRepairCleanup(root.resolve("failed-repair-cleanup"), archive, release, expected);
    }

    private static void verifyValidationBeforePromotion(Path packages, Path archive, MapRelease release,
            MapCompatibility expected) throws Exception {
        var admission = new ControlledRelease(1, false);
        var registry = new InstalledPackageRegistry(packages, admission::open);
        var destination = packages.resolve(release.selection().archiveSha256());
        try (var staged = stage(packages, archive, release)) {
            var committing = CompletableFuture.runAsync(() -> {
                try {
                    registry.commit(staged, release, expected);
                } catch (IOException failure) {
                    throw new CompletionException(failure);
                }
            });
            try {
                admission.releaseStarted.get(5, TimeUnit.SECONDS);
                assertFalse(Files.exists(destination));
                assertTrue(Files.isDirectory(staged.root()));
                assertFalse(committing.isDone());
            } finally {
                admission.canClose.complete(null);
                committing.get(10, TimeUnit.SECONDS);
            }
            assertTrue(Files.isDirectory(destination));
            assertEquals(1, admission.closeAttempts.get());
        }
    }

    private static void verifyRetainedStaging(Path packages, Path archive, MapRelease release, MapCompatibility expected)
            throws Exception {
        var admission = new ControlledRelease(1, true);
        var registry = new InstalledPackageRegistry(packages, admission::open);
        try (var staged = stage(packages, archive, release)) {
            var cancelled = new IoCancellation(() -> admission.opened.get() > 0);
            var failure = assertThrows(CancellationException.class,
                () -> registry.validateStaging(staged, expected, PackageLimits.DEFAULT, cancelled));
            assertInstanceOf(IOException.class, failure.getSuppressed()[0]);
            assertStagingRetained(staged);
            admission.canClose.complete(null);
            awaitStagingUnlocked(staged);
            assertFalse(Files.exists(staged.work()));
        } finally {
            admission.canClose.complete(null);
        }
    }

    private static void verifyRetainedPin(Path packages, Path archive, MapRelease release, MapCompatibility expected,
            boolean repair) throws Exception {
        var admission = new ControlledRelease(repair ? 2 : 1, true);
        var registry = new InstalledPackageRegistry(packages, admission::open);
        String digest = release.selection().archiveSha256();
        var lock = packages.resolveSibling(packages.getFileName() + "-locks").resolve(digest + ".lock");
        var journal = packages.resolveSibling(packages.getFileName() + "-receipts").resolve(digest + ".repair.json");
        try (var staged = stage(packages, archive, release)) {
            var failure = assertThrows(IOException.class, () -> {
                if (repair) registry.repairValidated(staged, release, expected);
                else registry.commit(staged, release, expected);
            });
            assertEquals("Injected cartography close failure", failure.getMessage());
            assertStagingRetained(staged);
            assertThrows(PackageInUseException.class, () -> PackageSourceLocks.exclusive(lock));
            assertFalse(Files.exists(packages.resolve(digest)));
            if (repair) assertTrue(Files.exists(journal));
            admission.canClose.complete(null);
            awaitStagingUnlocked(staged);
            assertEquals(repair, Files.exists(staged.root()));
            assertEquals(repair, Files.exists(journal));
            assertEquals(1, admission.closeAttempts.get());
            awaitSourceUnlocked(lock);
        } finally {
            admission.canClose.complete(null);
        }
    }

    private static void verifyRetriedRepairCleanup(Path packages, Path archive, MapRelease release, MapCompatibility expected)
            throws Exception {
        var cleanupAllowed = new AtomicBoolean();
        var successfulQuarantineDeletes = new AtomicInteger();
        var staging = stage(packages, archive, release);
        String digest = release.selection().archiveSha256();
        var destination = packages.resolve(digest);
        var journal = packages.resolveSibling(packages.getFileName() + "-receipts").resolve(digest + ".repair.json");
        var registry = new InstalledPackageRegistry(packages, MapStore::openSource, path -> {
            if (path.equals(staging.work()) && !cleanupAllowed.get()) throw new IOException("Injected repair cleanup failure");
            FileTreeOps.deleteTree(path);
            if (!path.equals(staging.work())) successfulQuarantineDeletes.incrementAndGet();
        });
        try (staging) {
            var failure = assertThrows(IOException.class, () -> registry.repairValidated(staging, release, expected));
            assertEquals("Injected repair cleanup failure", failure.getMessage());
            staging.close();
            assertTrue(Files.isDirectory(destination));
            assertTrue(Files.isDirectory(staging.work()));
            assertTrue(Files.exists(journal));
            assertThrows(PackageInUseException.class, () -> registry.remove(digest));

            cleanupAllowed.set(true);
            awaitStagingUnlocked(staging);
            awaitSourceUnlocked(packages.resolveSibling(packages.getFileName() + "-locks").resolve(digest + ".lock"));
            assertTrue(Files.isDirectory(destination));
            assertFalse(Files.exists(staging.work()));
            assertFalse(Files.exists(journal));
            assertEquals(1, successfulQuarantineDeletes.get());
        } finally {
            cleanupAllowed.set(true);
        }
    }

    private static PreparedPackage stage(Path packages, Path archive, MapRelease release) throws IOException {
        Files.createDirectories(packages);
        var work = Files.createTempDirectory(packages, ".install-");
        var ownership = PackageSourceLocks.exclusive(PreparedPackage.lockPath(work));
        var prepared = new PreparedPackage(work, release, ownership);
        try {
            Files.createDirectory(prepared.root());
            PackageArchive.extract(archive, prepared.root(), release, PackageLimits.DEFAULT, () -> false);
            return prepared;
        } catch (IOException | RuntimeException | Error failure) {
            net.methanium.veiled.infrastructure.lifecycle.ResourceCleanup.closeAfterFailure(prepared, failure);
            throw failure;
        }
    }

    private static void assertStagingRetained(PreparedPackage staged) throws IOException {
        staged.close();
        assertTrue(Files.isDirectory(staged.root()));
        assertThrows(PackageInUseException.class, () -> PackageSourceLocks.exclusive(PreparedPackage.lockPath(staged.work())));
    }

    private static void awaitStagingUnlocked(PreparedPackage staged) throws InterruptedException {
        var lock = PreparedPackage.lockPath(staged.work());
        long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(5);
        while (Files.exists(lock) && System.nanoTime() < deadline) Thread.sleep(10);
        assertFalse(Files.exists(lock), "Staging did not release its lock file");
    }

    private static void awaitSourceUnlocked(Path lock) throws IOException, InterruptedException {
        long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(5);
        while (true) {
            try (var ignored = PackageSourceLocks.exclusive(lock)) {
                return;
            } catch (PackageInUseException active) {
                if (System.nanoTime() >= deadline) throw active;
                Thread.sleep(10);
            }
        }
    }

    private static final class ControlledRelease {
        final AtomicInteger opened = new AtomicInteger();
        final AtomicInteger closeAttempts = new AtomicInteger();
        final CompletableFuture<Void> releaseStarted = new CompletableFuture<>();
        final CompletableFuture<Void> canClose = new CompletableFuture<>();
        private final int controlRead;
        private final boolean failFirst;

        ControlledRelease(int controlRead, boolean failFirst) {
            this.controlRead = controlRead;
            this.failFirst = failFirst;
        }

        MapStore.OpenedSource open(com.google.gson.JsonObject json, String id, boolean installed, Path directory,
                java.util.function.Consumer<CompletableFuture<Void>> failedOpen) throws IOException {
            var actual = MapStore.openSource(json, id, installed, directory, failedOpen);
            if (opened.incrementAndGet() != controlRead) return actual;

            var firstAttempt = new CompletableFuture<Void>();
            var backing = CartographyReadLease.owned(actual.cartography().document(), () -> {
                closeAttempts.incrementAndGet();
                if (failFirst) firstAttempt.completeExceptionally(new IOException("Injected cartography close failure"));
                releaseStarted.complete(null);
                return canClose.thenCompose(ignored -> actual.cartography().retireAndAwaitBackingRelease())
                    .whenComplete((ignored, failure) -> {
                        if (failure == null) firstAttempt.complete(null);
                        else firstAttempt.completeExceptionally(failure);
                    });
            });
            return new MapStore.OpenedSource(actual.metadata(), backing, firstAttempt);
        }
    }
}
