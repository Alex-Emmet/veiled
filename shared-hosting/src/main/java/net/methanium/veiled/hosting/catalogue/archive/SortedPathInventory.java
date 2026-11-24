package net.methanium.veiled.hosting.catalogue.archive;

import java.io.BufferedReader;
import java.io.BufferedWriter;
import java.io.IOException;
import java.io.OutputStreamWriter;
import java.io.Reader;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Base64;
import java.util.Comparator;
import java.util.TreeSet;

public final class SortedPathInventory implements AutoCloseable {
    private static final int RUN_ENTRIES = 2_048;
    private final Path work;
    private final PackageScratch scratch;
    private final PackageHashes.Checkpoint cancellation;
    private final Comparator<String> order;
    private final Path[] runs = new Path[Long.SIZE - 1];
    private final TreeSet<String> batch;
    private Path sorted;
    private boolean finished;

    public SortedPathInventory(Comparator<String> order, PackageHashes.Checkpoint cancellation) throws IOException {
        this.cancellation = cancellation;
        this.order = order;
        batch = new TreeSet<>(order);
        work = Files.createTempDirectory("veiled-path-inventory-");
        try {
            scratch = PackageScratch.track(work);
        } catch (IOException | RuntimeException failure) {
            try { Files.delete(work); }
            catch (IOException cleanup) { failure.addSuppressed(cleanup); }
            throw failure;
        }
    }

    public void add(String name) throws IOException {
        if (finished) throw new IllegalStateException("Path inventory is sealed");
        cancellation.check();
        if (!batch.add(name)) throw duplicate(name);
        if (batch.size() == RUN_ENTRIES) flush();
    }

    public Cursor finish() throws IOException {
        if (!finished) {
            flush();
            for (Path run : runs) {
                if (run != null) sorted = sorted == null ? run : merge(run, sorted);
            }
            finished = true;
        }
        return sorted == null ? new Cursor(new BufferedReader(Reader.nullReader())) : read(sorted);
    }

    private void flush() throws IOException {
        if (batch.isEmpty()) return;
        Path run = Files.createTempFile(work, "run", ".txt");
        try (var output = writer(run)) {
            for (String name : batch) line(output, name);
        }
        batch.clear();
        for (int level = 0; level < runs.length; level++) {
            if (runs[level] == null) {
                runs[level] = run;
                return;
            }
            run = merge(runs[level], run);
            runs[level] = null;
        }
        throw new IOException("Path inventory exceeds its ordinal representation");
    }

    private Path merge(Path left, Path right) throws IOException {
        Path target = Files.createTempFile(work, "merge", ".txt");
        try (var first = read(left); var second = read(right);
                var output = writer(target)) {
            String a = first.next(), b = second.next();
            while (a != null || b != null) {
                cancellation.check();
                int comparison = a == null ? 1 : b == null ? -1 : order.compare(a, b);
                if (comparison == 0) throw duplicate(a);
                if (comparison < 0) {
                    line(output, a);
                    a = first.next();
                } else {
                    line(output, b);
                    b = second.next();
                }
            }
        }
        Files.delete(left);
        Files.delete(right);
        return target;
    }

    private static Cursor read(Path file) throws IOException {
        return new Cursor(Files.newBufferedReader(file, StandardCharsets.US_ASCII));
    }

    private BufferedWriter writer(Path file) throws IOException {
        return new BufferedWriter(new OutputStreamWriter(
            scratch.open(file, java.nio.file.StandardOpenOption.WRITE), StandardCharsets.US_ASCII));
    }

    private static void line(BufferedWriter writer, String name) throws IOException {
        writer.write(Base64.getEncoder().encodeToString(name.getBytes(StandardCharsets.UTF_8)));
        writer.write('\n');
    }

    private static IOException duplicate(String name) { return new DuplicatePath(name); }

    public static final class DuplicatePath extends IOException {
        private DuplicatePath(String name) { super("Conflicting path " + name); }
    }

    @Override public void close() throws IOException {
        try (scratch) {
            try (var files = Files.newDirectoryStream(work)) {
                for (var file : files) Files.delete(file);
            }
            Files.delete(work);
        }
    }

    public static final class Cursor implements AutoCloseable {
        private final BufferedReader input;

        private Cursor(BufferedReader input) { this.input = input; }

        public String next() throws IOException {
            String line = input.readLine();
            return line == null ? null : new String(Base64.getDecoder().decode(line), StandardCharsets.UTF_8);
        }

        @Override public void close() throws IOException { input.close(); }
    }
}
