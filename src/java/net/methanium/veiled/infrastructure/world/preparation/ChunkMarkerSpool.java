package net.methanium.veiled.infrastructure.world.preparation;

import java.io.BufferedInputStream;
import java.io.BufferedOutputStream;
import java.io.DataInputStream;
import java.io.DataOutputStream;
import java.io.IOException;
import java.io.RandomAccessFile;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Arrays;
import net.methanium.veiled.infrastructure.world.storage.IoCancellation;

final class ChunkMarkerSpool implements AutoCloseable {
    private final long[] buffer = new long[1024];
    private final Path[] runs = new Path[64];
    private Path directory;
    private RandomAccessFile index;
    private int buffered;
    private long entries;

    void add(long packed, IoCancellation cancellation) throws IOException {
        buffer[buffered++] = packed;
        if (buffered == buffer.length) flush(cancellation);
    }

    private void flush(IoCancellation cancellation) throws IOException {
        if (buffered == 0) return;
        if (directory == null) directory = Files.createTempDirectory("veiled-chunk-markers-");
        Arrays.sort(buffer, 0, buffered);
        Path run = Files.createTempFile(directory, "run-", ".bin");
        try (var output = new DataOutputStream(new BufferedOutputStream(Files.newOutputStream(run)))) {
            for (int i = 0; i < buffered; i++) {
                cancellation.check();
                if (i == 0 || buffer[i] != buffer[i - 1]) output.writeLong(buffer[i]);
            }
        }
        buffered = 0;
        int level = 0;
        while (runs[level] != null) {
            run = merge(runs[level], run, cancellation);
            runs[level++] = null;
        }
        runs[level] = run;
    }

    private Path merge(Path left, Path right, IoCancellation cancellation) throws IOException {
        Path merged = Files.createTempFile(directory, "merge-", ".bin");
        try (var a = new DataInputStream(new BufferedInputStream(Files.newInputStream(left)));
                var b = new DataInputStream(new BufferedInputStream(Files.newInputStream(right)));
                var output = new DataOutputStream(new BufferedOutputStream(Files.newOutputStream(merged)))) {
            long remainingA = Files.size(left) / Long.BYTES;
            long remainingB = Files.size(right) / Long.BYTES;
            long valueA = remainingA == 0 ? 0 : a.readLong();
            long valueB = remainingB == 0 ? 0 : b.readLong();
            while (remainingA > 0 || remainingB > 0) {
                cancellation.check();
                long value = remainingB == 0 || remainingA > 0 && valueA <= valueB ? valueA : valueB;
                output.writeLong(value);
                if (remainingA > 0 && valueA == value && --remainingA > 0) valueA = a.readLong();
                if (remainingB > 0 && valueB == value && --remainingB > 0) valueB = b.readLong();
            }
        }
        Files.delete(left);
        Files.delete(right);
        return merged;
    }

    void finish(IoCancellation cancellation) throws IOException {
        flush(cancellation);
        Path merged = null;
        for (int i = 0; i < runs.length; i++) {
            if (runs[i] == null) continue;
            merged = merged == null ? runs[i] : merge(merged, runs[i], cancellation);
            runs[i] = null;
        }
        if (merged != null) {
            index = new RandomAccessFile(merged.toFile(), "r");
            entries = index.length() / Long.BYTES;
        }
    }

    long size() { return entries; }

    long get(long ordinal) throws IOException {
        index.seek(Math.multiplyExact(ordinal, Long.BYTES));
        return index.readLong();
    }

    boolean contains(long packed) throws IOException {
        long low = 0, high = entries - 1;
        while (low <= high) {
            long middle = low + (high - low) / 2;
            long value = get(middle);
            if (value == packed) return true;
            if (value < packed) low = middle + 1;
            else high = middle - 1;
        }
        return false;
    }

    @Override public void close() throws IOException {
        if (index != null) {
            index.close();
            index = null;
        }
        if (directory == null) return;
        try (var files = Files.newDirectoryStream(directory)) {
            for (var file : files) Files.deleteIfExists(file);
        }
        Files.deleteIfExists(directory);
        directory = null;
    }
}
