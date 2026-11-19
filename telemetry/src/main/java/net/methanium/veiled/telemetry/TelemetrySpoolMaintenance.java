package net.methanium.veiled.telemetry;

import java.io.IOException;
import java.nio.file.*;
import java.util.Arrays;
import java.util.Iterator;
import java.util.UUID;
import java.util.function.LongSupplier;

final class TelemetrySpoolMaintenance implements AutoCloseable {
    record MemoryCandidate(long sequence, long created, int attempts, boolean protectedEntry) {}
    interface Entries {
        MemoryCandidate nextMemory(long after);
        void expireMemory(long sequence);
        boolean protectedPath(Path path);
        boolean retirementPending();
        void retire(Path path, long bytes);
        void missing();
        void failed();
        void closeFailed();
    }

    private final Path directory;
    private final TelemetrySpoolStore spool;
    private final TelemetryLimits limits;
    private final DurableTransport.MaintenanceBudget budget;
    private final LongSupplier nanos;
    private final Entries entries;
    private long memoryCursor;
    private DirectoryStream<Path> stream;
    private Iterator<Path> iterator;

    TelemetrySpoolMaintenance(Path directory, TelemetrySpoolStore spool, TelemetryLimits limits,
            DurableTransport.MaintenanceBudget budget, LongSupplier nanos, Entries entries) {
        this.directory = directory;
        this.spool = spool;
        this.limits = limits;
        this.budget = budget;
        this.nanos = nanos;
        this.entries = entries;
    }

    void step(long now) {
        long start = nanos.getAsLong();
        int examined = 0, deleted = 0;
        while (withinBudget(examined, deleted, start)) {
            var next = entries.nextMemory(memoryCursor);
            if (next == null) { memoryCursor = 0; break; }
            memoryCursor = next.sequence();
            examined++;
            if (!next.protectedEntry() && expired(next.created(), next.attempts(), now)) {
                entries.expireMemory(next.sequence());
                deleted++;
            }
        }
        if (!spool.available()) return;
        try {
            if (iterator == null) {
                stream = Files.newDirectoryStream(directory);
                iterator = stream.iterator();
            }
            while (withinBudget(examined, deleted, start)) {
                if (!iterator.hasNext()) { close(); break; }
                Path path = iterator.next();
                examined++;
                if (!path.getFileName().toString().endsWith(".env") || entries.protectedPath(path)) continue;
                try {
                    var attributes = Files.readAttributes(path, java.nio.file.attribute.BasicFileAttributes.class, LinkOption.NOFOLLOW_LINKS);
                    if (!attributes.isRegularFile()) continue;
                    if (retire(path, now) && !entries.retirementPending()) {
                        entries.retire(path, attributes.size());
                        deleted++;
                    }
                } catch (NoSuchFileException missing) { entries.missing(); }
            }
        } catch (IOException | RuntimeException failure) {
            close();
            entries.failed();
        }
    }

    private boolean withinBudget(int examined, int deleted, long start) {
        return examined < budget.entries() && deleted < budget.deletions() && nanos.getAsLong() - start < budget.nanos();
    }

    private boolean expired(long created, int attempts, long now) {
        return DurableTransport.expired(created, now, limits.retentionMillis()) || attempts >= limits.maxAttempts();
    }

    private boolean retire(Path path, long now) {
        String[] parts = path.getFileName().toString().replaceFirst("\\.env$", "").split("-");
        try {
            if (parts.length != 7 && parts.length != 8) throw new IllegalArgumentException();
            long created = Long.parseLong(parts[0]);
            UUID.fromString(String.join("-", Arrays.copyOfRange(parts, 1, 6)));
            int attempts = Integer.parseInt(parts[6]);
            long deadline = parts.length == 8 ? Long.parseLong(parts[7]) : 0;
            if (created < 0 || attempts < 0 || deadline < 0) throw new IllegalArgumentException();
            return expired(created, attempts, now);
        } catch (RuntimeException invalid) { return true; }
    }

    @Override public void close() {
        if (stream != null) try { stream.close(); }
        catch (IOException failure) { entries.closeFailed(); }
        stream = null;
        iterator = null;
    }
}
