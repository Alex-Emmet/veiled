package net.methanium.veiled.debug.client;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.*;
import java.util.Comparator;
import java.util.List;

/** Worker-thread-only bounded storage. These files are never automatically replayed to a server. */
public final class DiagnosticReportStore {
    private final Path directory;
    private final int retainedReports;

    public DiagnosticReportStore(Path directory, int retainedReports) {
        if (retainedReports < 1 || retainedReports > 128) throw new IllegalArgumentException("retention");
        this.directory = directory;
        this.retainedReports = retainedReports;
    }

    public Path write(DiagnosticReport report, byte[] encoded) throws IOException {
        if (encoded.length > DiagnosticJson.MAX_BYTES) throw new IOException("Diagnostic report exceeds byte limit");
        Files.createDirectories(directory);
        Path destination = directory.resolve("incident-" + report.id() + ".json");
        Path temporary = Files.createTempFile(directory, "incident-", ".tmp");
        try {
            Files.write(temporary, encoded);
            try {
                Files.move(temporary, destination, StandardCopyOption.ATOMIC_MOVE);
            } catch (AtomicMoveNotSupportedException unsupported) {
                Files.move(temporary, destination);
            }
        } finally {
            Files.deleteIfExists(temporary);
        }
        // Filesystem timestamps can tie or move backwards. Reserve a slot for
        // this publication so write() never prunes the path it just returned.
        int remaining = retainedReports - 1;
        for (Path retained : reports()) {
            if (retained.equals(destination)) continue;
            if (remaining > 0) remaining--;
            else Files.deleteIfExists(retained);
        }
        return destination;
    }

    public Path write(DiagnosticReport report) throws IOException {
        return write(report, DiagnosticJson.encode(report).getBytes(StandardCharsets.UTF_8));
    }

    public void clear() throws IOException {
        for (Path report : reports()) Files.deleteIfExists(report);
    }

    private List<Path> reports() throws IOException {
        if (!Files.isDirectory(directory)) return List.of();
        try (var files = Files.list(directory)) {
            return files.filter(path -> Files.isRegularFile(path, LinkOption.NOFOLLOW_LINKS))
                .filter(path -> path.getFileName().toString().matches("incident-[a-f0-9-]{36}\\.json"))
                .sorted(Comparator.comparingLong(DiagnosticReportStore::modified).reversed()
                    .thenComparing(path -> path.getFileName().toString()))
                .toList();
        }
    }

    private static long modified(Path path) {
        try { return Files.getLastModifiedTime(path, LinkOption.NOFOLLOW_LINKS).toMillis(); }
        catch (IOException ignored) { return Long.MIN_VALUE; }
    }
}
