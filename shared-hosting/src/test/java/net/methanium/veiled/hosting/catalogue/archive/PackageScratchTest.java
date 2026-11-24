package net.methanium.veiled.hosting.catalogue.archive;

import java.io.IOException;
import java.io.OutputStream;
import java.nio.file.FileStore;
import java.nio.file.attribute.FileAttributeView;
import java.nio.file.attribute.FileStoreAttributeView;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Executors;
import java.util.concurrent.atomic.AtomicLong;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

class PackageScratchTest {
    @Test
    void concurrentClaimsShareOneBudget() throws Exception {
        var disk = new Disk(1_000);
        var start = new CountDownLatch(1);
        try (var jobs = Executors.newFixedThreadPool(2)) {
            var first = jobs.submit(() -> claim(disk, start));
            var second = jobs.submit(() -> claim(disk, start));
            start.countDown();
            try (var admitted = first.get(); var other = second.get()) {
                assertNotEquals(admitted == null, other == null);
                assertThrows(StorageBudget.InsufficientStorageException.class, () -> new PackageScratch(disk, disk, 401, false));
            }
        }
        try (var reclaimed = new PackageScratch(disk, disk, 1_000, false)) {
            reclaimed.requireRemaining(1_000);
        }
    }

    @Test
    void physicalWritesReplacePromisesInTheSharedBudget() throws Exception {
        var disk = new Disk(1_000);
        try (var first = new PackageScratch(disk, disk, 800, false);
                var output = first.meter(disk.output(), 1_000)) {
            output.write(new byte[300]);
            assertThrows(StorageBudget.InsufficientStorageException.class, () -> new PackageScratch(disk, disk, 201, false));
            try (var concurrent = new PackageScratch(disk, disk, 200, false)) {
                concurrent.requireRemaining(200);
                assertThrows(StorageBudget.InsufficientStorageException.class, () -> output.write(new byte[501]));
            }
            output.write(new byte[500]);
            assertEquals(200, disk.free.get());
        }
    }

    @Test
    void growingWriterChecksTheFilesystemBeforeItWrites() throws Exception {
        var disk = new Disk(1_000);
        try (var existing = new PackageScratch(disk, disk, 800, false);
                var next = new PackageScratch(disk, disk, 0, true);
                var output = next.meter(disk.output(), 1_000)) {
            assertThrows(StorageBudget.InsufficientStorageException.class, () -> output.write(new byte[201]));
            assertEquals(1_000, disk.free.get());
            output.write(new byte[200]);
        }
        assertEquals(800, disk.free.get());
    }

    private static PackageScratch claim(Disk disk, CountDownLatch start) throws Exception {
        start.await();
        try {
            return new PackageScratch(disk, disk, 600, false);
        } catch (StorageBudget.InsufficientStorageException denied) {
            return null;
        }
    }

    private static final class Disk extends FileStore {
        private final AtomicLong free;

        Disk(long free) { this.free = new AtomicLong(free); }

        OutputStream output() {
            return new OutputStream() {
                @Override public void write(int value) { free.decrementAndGet(); }
                @Override public void write(byte[] bytes, int offset, int length) { free.addAndGet(-length); }
            };
        }

        @Override public String name() { return "test"; }
        @Override public String type() { return "test"; }
        @Override public boolean isReadOnly() { return false; }
        @Override public long getTotalSpace() { return Long.MAX_VALUE; }
        @Override public long getUsableSpace() { return StorageBudget.RESERVE_BYTES + free.get(); }
        @Override public long getUnallocatedSpace() { return getUsableSpace(); }
        @Override public boolean supportsFileAttributeView(Class<? extends FileAttributeView> type) { return false; }
        @Override public boolean supportsFileAttributeView(String name) { return false; }
        @Override public <V extends FileStoreAttributeView> V getFileStoreAttributeView(Class<V> type) { return null; }
        @Override public Object getAttribute(String attribute) throws IOException { throw new IOException(attribute); }
    }
}
