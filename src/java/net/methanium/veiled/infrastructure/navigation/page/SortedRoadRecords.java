package net.methanium.veiled.infrastructure.navigation.page;

import java.io.BufferedInputStream;
import java.io.BufferedOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Comparator;
import net.methanium.veiled.hosting.catalogue.archive.PackageScratch;
import net.methanium.veiled.infrastructure.world.storage.FileTreeOps;

final class SortedRoadRecords implements AutoCloseable {
    private static final int BUFFER_BYTES = 64 << 10;
    private final Path directory;
    private final PackageScratch reservation;
    private final int size;
    private final Comparator<byte[]> order;
    private final Runnable checkpoint;
    private final ArrayList<byte[]> buffer = new ArrayList<>();
    private final ArrayList<Path> levels = new ArrayList<>();
    private final int bufferedRecords;
    private long runId;

    SortedRoadRecords(Path scratch, int size, Comparator<byte[]> order, Runnable checkpoint) throws IOException {
        this.size = size;
        this.order = order;
        this.checkpoint = checkpoint;
        reservation = PackageScratch.track(scratch);
        directory = Files.createTempDirectory(scratch, "road-sort-");
        bufferedRecords = Math.max(1, BUFFER_BYTES / size);
    }

    void add(byte[] record) throws IOException {
        if (record.length != size) throw new IllegalArgumentException("Invalid sorted road record length");
        buffer.add(record);
        if (buffer.size() == bufferedRecords) flush();
    }

    @FunctionalInterface
    interface Consumer { void accept(byte[] record) throws IOException; }

    void visitUnique(Comparator<byte[]> distinct, Consumer consumer) throws IOException {
        visit(new Consumer() {
            private byte[] previous;

            @Override public void accept(byte[] record) throws IOException {
                if (previous == null || distinct.compare(previous, record) != 0) {
                    consumer.accept(record);
                    previous = record;
                }
            }
        });
    }

    void visit(Consumer consumer) throws IOException {
        if (levels.isEmpty()) {
            buffer.sort(order);
            for (var record : buffer) {
                checkpoint.run();
                consumer.accept(record);
            }
            return;
        }
        flush();
        Path sorted = null;
        for (var run : levels) {
            if (run != null) sorted = sorted == null ? run : merge(sorted, run);
        }
        if (sorted == null) return;
        try (var input = input(sorted)) {
            for (byte[] record; (record = read(input)) != null;) {
                checkpoint.run();
                consumer.accept(record);
            }
        }
    }

    private void flush() throws IOException {
        if (buffer.isEmpty()) return;
        buffer.sort(order);
        var run = next();
        try (var out = new BufferedOutputStream(reservation.open(run))) {
            for (var record : buffer) {
                checkpoint.run();
                out.write(record);
            }
        }
        buffer.clear();
        int level = 0;
        while (level < levels.size() && levels.get(level) != null) {
            run = merge(levels.set(level++, null), run);
        }
        if (level == levels.size()) levels.add(run);
        else levels.set(level, run);
    }

    private Path merge(Path left, Path right) throws IOException {
        var merged = next();
        try (var a = input(left); var b = input(right);
                var out = new BufferedOutputStream(reservation.open(merged))) {
            byte[] first = read(a), second = read(b);
            while (first != null || second != null) {
                checkpoint.run();
                if (second == null || first != null && order.compare(first, second) <= 0) {
                    out.write(first);
                    first = read(a);
                } else {
                    out.write(second);
                    second = read(b);
                }
            }
        }
        Files.delete(left);
        Files.delete(right);
        return merged;
    }

    private byte[] read(InputStream input) throws IOException {
        var record = input.readNBytes(size);
        if (record.length == 0) return null;
        if (record.length != size) throw new IOException("Truncated sorted road record");
        return record;
    }

    private Path next() {
        runId = Math.incrementExact(runId);
        return directory.resolve(Long.toString(runId));
    }

    private static InputStream input(Path path) throws IOException {
        return new BufferedInputStream(Files.newInputStream(path));
    }

    @Override public void close() throws IOException {
        try (reservation) { FileTreeOps.deleteTree(directory); }
    }
}
