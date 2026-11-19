package net.methanium.veiled.telemetry;

import io.sentry.*;
import io.sentry.transport.ITransport;
import io.sentry.transport.RateLimiter;
import java.io.*;
import java.net.HttpURLConnection;
import java.nio.file.*;
import java.security.MessageDigest;
import java.util.*;

// Storage mutations are serialized; the HTTP worker never owns or mutates outbox files.
final class DurableTransport implements ITransport {
    private final ISerializer serializer;
    private final RequestDetails request;
    private final TelemetryLimits limits;
    private final Path directory;
    private final boolean deliveryEnabled;
    private final TelemetrySpoolStore spool;
    private final NavigableMap<Long, MemoryEntry> memory = new TreeMap<>();
    private long memorySequence;
    private final java.util.function.LongSupplier wallMillis;
    private final TelemetrySpoolMaintenance maintenance;
    private boolean totalsReliable = true;
    private PendingSettlement pendingSettlement;
    private PendingSettlement pendingRetirement;
    record MaintenanceBudget(int entries, int deletions, long nanos) {
        MaintenanceBudget {
            if (entries < 1 || deletions < 1 || nanos < 1) throw new IllegalArgumentException("maintenance budget");
        }
    }
    private static final class PendingSettlement {
        final Path path;
        final MemoryEntry memory;
        final long bytes;
        boolean stateSaved, deleted;
        PendingSettlement(Path path, MemoryEntry memory, long bytes) {
            this.path = path; this.memory = memory; this.bytes = bytes;
        }
    }
    private long memoryBytes;
    private volatile long persisted, attempted, accepted, retries, lost, storageFailures, pendingBytes, lastAttempt, lastAccepted;
    private volatile int pendingItems;
    private volatile int memoryPending;
    private volatile String lastFailure = "";
    private volatile String storageState = "MEMORY_ONLY";
    private final TelemetryDeliveryPolicy deliveryPolicy;
    private boolean closed;
    private final java.util.concurrent.ExecutorService http = java.util.concurrent.Executors.newSingleThreadExecutor(
        Thread.ofPlatform().daemon().name("veiled-telemetry-http").factory());
    interface StorageFaults {
        default void stateWrite() throws IOException {}
        default void delete(Path path) throws IOException {}
        default void directoryForce() throws IOException {}
    }
    private StorageFaults storageFaults = new StorageFaults() {};
    synchronized void storageFaults(StorageFaults faults) { storageFaults = java.util.Objects.requireNonNull(faults); }
    private Delivery inFlight;
    private record Response(int status, String rateLimits, String retryAfter) {}
    private record Delivery(Path path, MemoryEntry memory, java.util.concurrent.Future<Response> response) {}

    private static final class MemoryEntry {
        final byte[] bytes;
        final long created;
        int attempts;
        long deadline;
        MemoryEntry(byte[] bytes, long created) { this.bytes = bytes; this.created = created; }
    }

    DurableTransport(SentryOptions options, RequestDetails request, Path root, TelemetryPolicy policy) {
        this(options, request, root, policy, System::currentTimeMillis, System::nanoTime,
            new MaintenanceBudget(32, 8, 2_000_000));
    }

    DurableTransport(SentryOptions options, RequestDetails request, Path root, TelemetryPolicy policy,
            java.util.function.LongSupplier wallMillis, java.util.function.LongSupplier monotonicNanos,
            MaintenanceBudget budget) {
        this.wallMillis = wallMillis;
        serializer = options.getSerializer();
        deliveryPolicy = new TelemetryDeliveryPolicy(serializer, wallMillis);
        this.request = request; limits = policy.limits();
        deliveryEnabled = !policy.dsn().isEmpty();
        try {
            var digest = MessageDigest.getInstance("SHA-256").digest(policy.dsn().getBytes(java.nio.charset.StandardCharsets.UTF_8));
            directory = root.resolve(HexFormat.of().formatHex(digest, 0, 12));
        } catch (java.security.NoSuchAlgorithmException failure) { throw new IllegalStateException(failure); }
        spool = new TelemetrySpoolStore(directory, () -> storageFaults.directoryForce(), () -> storageFailures++);
        maintenance = new TelemetrySpoolMaintenance(directory, spool, limits, budget, monotonicNanos,
            new TelemetrySpoolMaintenance.Entries() {
                public TelemetrySpoolMaintenance.MemoryCandidate nextMemory(long after) {
                    var next = memory.higherEntry(after);
                    if (next == null) return null;
                    var entry = next.getValue();
                    return new TelemetrySpoolMaintenance.MemoryCandidate(next.getKey(), entry.created,
                        entry.attempts, protectedMemory(entry));
                }
                public void expireMemory(long sequence) {
                    var entry = memory.remove(sequence);
                    memoryBytes -= entry.bytes.length;
                    lost++; lastFailure = "UNPERSISTED_EXPIRED";
                }
                public boolean protectedPath(Path path) { return DurableTransport.this.protectedPath(path); }
                public boolean retirementPending() { return pendingRetirement != null; }
                public void retire(Path path, long bytes) {
                    lost++; lastFailure = "EXPIRED_OR_EVICTED";
                    pendingRetirement = new PendingSettlement(path, null, bytes);
                    finishSettlement();
                }
                public void missing() { totalsReliable = false; }
                public void failed() { storageFailures++; storageState = "DEGRADED"; lastFailure = "OUTBOX_IO_FAILED"; }
                public void closeFailed() { storageFailures++; }
            });
        try {
            spool.open();
            if (!spool.available()) { storageState = "LOCK_UNAVAILABLE"; lastFailure = "OUTBOX_LOCK_UNAVAILABLE"; }
            else {
                storageState = "DURABLE";
                try { spool.forceDirectory(); }
                catch (IOException | UnsupportedOperationException unavailable) {
                    spool.disableDirectoryForce();
                    storageState = "DEGRADED_DIRECTORY_DURABILITY";
                    lastFailure = "DIRECTORY_FORCE_UNAVAILABLE";
                    storageFailures++;
                }
                readState(); refresh();
            }
        } catch (IOException | RuntimeException failure) { storageFailures++; lastFailure = "PERSISTENCE_FAILED"; spool.close(); }
    }

    @Override public synchronized void send(SentryEnvelope envelope, Hint hint) {
        Object sdkHint = hint == null ? null : io.sentry.util.HintUtils.getSentrySdkHint(hint);
        boolean durable = false;
        try { durable = persist(envelope); }
        finally { if (sdkHint instanceof TelemetryRuntime.PersistenceReceipt receipt) receipt.completion().complete(durable); }
    }

    private boolean persist(SentryEnvelope envelope) {
        if (closed) { lost++; lastFailure = "TRANSPORT_CLOSED"; return false; }
        byte[] bytes;
        try (var output = new ByteArrayOutputStream()) {
            serializer.serialize(envelope, new FilterOutputStream(output) {
                private int count;
                @Override public void write(int b) throws IOException { if (++count > limits.itemBytes()) throw new IOException("too large"); out.write(b); }
                @Override public void write(byte[] b, int off, int len) throws IOException {
                    if (len > limits.itemBytes() - count) throw new IOException("too large"); count += len; out.write(b, off, len);
                }
            });
            bytes = output.toByteArray();
        } catch (Exception failure) { lost++; lastFailure = "ENCODING_OR_SIZE_FAILED"; saveState(); return false; }
        boolean terminal = false;
        try {
            for (var item : envelope.getItems()) {
                if (item.getHeader().getType() != SentryItemType.Event) continue;
                var event = item.getEvent(serializer);
                if (event != null && "CLIENT_CRASH".equals(event.getExtra("failure_point"))) { terminal = true; break; }
            }
        } catch (Exception ignored) { }
        int itemLimit = terminal ? limits.outboxItems() : limits.outboxItems() - 1;
        long byteLimit = terminal ? limits.outboxBytes() : limits.outboxBytes() - limits.itemBytes();
        if (spool.available()) {
            try {
                maintenanceStep(wallMillis.getAsLong());
                refresh();
                if (pendingItems >= itemLimit || bytes.length > byteLimit - Math.min(pendingBytes, byteLimit)) {
                    lost++; lastFailure = "OUTBOX_FULL"; saveState(); return false;
                }
                String name = wallMillis.getAsLong() + "-" + UUID.randomUUID() + "-0-0.env";
                try { spool.writeAtomic(directory.resolve(name), bytes); }
                catch (TelemetrySpoolStore.PublishedButNotForced failure) {
                    storageFailures++; storageState = "DEGRADED"; lastFailure = "DIRECTORY_FORCE_FAILED";
                    try { refresh(); } catch (IOException ignored) { storageFailures++; }
                    return false;
                }
                persisted++; refresh(); return spool.directoryForceSupported();
            } catch (IOException failure) { storageFailures++; storageState = "DEGRADED"; lastFailure = "PERSISTENCE_FAILED"; }
        }
        if (memory.size() >= itemLimit || bytes.length > byteLimit - memoryBytes) {
            lost++; lastFailure = "MEMORY_OUTBOX_FULL";
        } else { memory.put(++memorySequence, new MemoryEntry(bytes, wallMillis.getAsLong())); memoryBytes += bytes.length; }
        updateMemoryStatus();
        return false;
    }

    synchronized void retryOne() {
        if (closed) return;
        if (inFlight != null && inFlight.response().isDone()) settleDelivery();
        maintenanceStep(wallMillis.getAsLong());
        if (!deliveryEnabled || inFlight != null || pendingSettlement != null
                || wallMillis.getAsLong() < deliveryPolicy.globalDeadline()) return;
        for (var entry : memory.values()) {
            try {
                if (entry.deadline <= wallMillis.getAsLong() && deliveryPolicy.limitedUntil(entry.bytes) <= wallMillis.getAsLong()) {
                    retryMemory(entry); return;
                }
            } catch (IOException | RuntimeException invalid) {
                memory.values().remove(entry); memoryBytes -= entry.bytes.length;
                lost++; lastFailure = "CORRUPT_MEMORY_ENTRY"; updateMemoryStatus(); return;
            }
        }
        if (!spool.available()) return;
        try {
            for (Path path : spool.entries(limits.outboxItems())) {
                String name = path.getFileName().toString();
                String[] parts = name.substring(0, name.length() - 4).split("-");
                long created, deadline; int attempts;
                try {
                    if (parts.length != 7 && parts.length != 8) throw new IllegalArgumentException();
                    created = Long.parseLong(parts[0]);
                    UUID.fromString(String.join("-", Arrays.copyOfRange(parts, 1, 6)));
                    attempts = Integer.parseInt(parts[6]); deadline = parts.length == 8 ? Long.parseLong(parts[7]) : 0;
                    if (created < 0 || attempts < 0 || deadline < 0 || !Files.isRegularFile(path, LinkOption.NOFOLLOW_LINKS)) throw new IllegalArgumentException();
                } catch (RuntimeException invalid) { terminal(path, "CORRUPT_OUTBOX_ENTRY"); return; }
                if (expired(created, wallMillis.getAsLong(), limits.retentionMillis()) || attempts >= limits.maxAttempts()) {
                    terminal(path, "EXPIRED_OR_EVICTED"); return;
                }
                if (deadline > wallMillis.getAsLong()) continue;
                byte[] bytes;
                try (var input = Files.newInputStream(path, LinkOption.NOFOLLOW_LINKS)) { bytes = input.readNBytes(limits.itemBytes() + 1); }
                try {
                    if (bytes.length == 0 || bytes.length > limits.itemBytes()
                            || serializer.deserializeEnvelope(new ByteArrayInputStream(bytes)) == null) {
                        terminal(path, "CORRUPT_OUTBOX_ENTRY"); return;
                    }
                } catch (RuntimeException invalid) { terminal(path, "CORRUPT_OUTBOX_ENTRY"); return; }
                if (deliveryPolicy.limitedUntil(bytes) > wallMillis.getAsLong()) continue;
                String prefix = String.join("-", Arrays.copyOfRange(parts, 0, 6));
                long next = deliveryPolicy.backoff(attempts);
                Path attemptedPath = path.resolveSibling(prefix + "-" + (attempts + 1) + "-" + next + ".env");
                Files.move(path, attemptedPath, StandardCopyOption.ATOMIC_MOVE);
                spool.forceDirectory();
                beginDelivery(bytes, attemptedPath, null);
                refresh(); return;
            }
        } catch (IOException | RuntimeException failure) { storageFailures++; storageState = "DEGRADED"; lastFailure = "OUTBOX_IO_FAILED"; deliveryPolicy.storageFailure(); }
    }

    private void retryMemory(MemoryEntry entry) {
        if (entry.deadline > wallMillis.getAsLong()) return;
        if (expired(entry.created, wallMillis.getAsLong(), limits.retentionMillis()) || entry.attempts >= limits.maxAttempts()) {
            lost++; lastFailure = "UNPERSISTED_EXPIRED"; memory.values().remove(entry); memoryBytes -= entry.bytes.length;
        } else {
            entry.deadline = deliveryPolicy.backoff(entry.attempts++);
            beginDelivery(entry.bytes, null, entry);
        }
        saveState(); updateMemoryStatus();
    }

    private void beginDelivery(byte[] bytes, Path path, MemoryEntry entry) {
        attempted++; lastAttempt = wallMillis.getAsLong();
        inFlight = new Delivery(path, entry, http.submit(() -> sendHttp(bytes)));
    }

    private void settleDelivery() {
        var delivery = inFlight;
        Response response;
        try { response = delivery.response().get(); }
        catch (InterruptedException interrupted) { Thread.currentThread().interrupt(); return; }
        catch (java.util.concurrent.ExecutionException | java.util.concurrent.CancellationException failure) {
            response = new Response(0, null, null);
        }
        int code = response.status();
        deliveryPolicy.response(code, response.rateLimits(), response.retryAfter());
        boolean acceptedResponse = code >= 200 && code < 300;
        boolean permanent = code >= 300 && code < 500 && code != 408 && code != 429;
        if (acceptedResponse) { accepted++; lastAccepted = wallMillis.getAsLong(); }
        else if (permanent) { lost++; lastFailure = "PERMANENT_REJECTION"; }
        else { retries++; lastFailure = code == 0 ? "SUBMISSION_UNKNOWN" : "HTTP_" + code; }
        inFlight = null;
        if (acceptedResponse || permanent) {
            long bytes = 0;
            if (delivery.path() != null) {
                try { bytes = Files.size(delivery.path()); }
                catch (IOException failure) { totalsReliable = false; }
            }
            pendingSettlement = new PendingSettlement(delivery.path(), delivery.memory(), bytes);
            finishSettlement();
        } else saveState();
    }

    private void finishSettlement() {
        if (finishDisposition(pendingSettlement)) pendingSettlement = null;
        if (finishDisposition(pendingRetirement)) pendingRetirement = null;
    }

    private boolean finishDisposition(PendingSettlement pending) {
        if (pending == null) return true;
        try {
            if (!pending.stateSaved) {
                if (spool.available() && !saveState()) return false;
                pending.stateSaved = true;
            }
            if (!pending.deleted) {
                if (pending.path != null) {
                    storageFaults.delete(pending.path);
                    Files.deleteIfExists(pending.path);
                    spool.retired(pending.bytes);
                }
                if (pending.memory != null && memory.values().remove(pending.memory)) memoryBytes -= pending.memory.bytes.length;
                pending.deleted = true;
            }
            if (pending.path != null) spool.forceDirectory();
            updateMemoryStatus(); return true;
        } catch (IOException | RuntimeException failure) {
            storageFailures++; storageState = "DEGRADED"; lastFailure = "SETTLEMENT_FAILED"; return false;
        }
    }

    static boolean expired(long created, long now, long retentionMillis) {
        return now >= created && now - created > retentionMillis;
    }

    private boolean protectedPath(Path path) {
        return inFlight != null && path.equals(inFlight.path())
            || pendingSettlement != null && path.equals(pendingSettlement.path)
            || pendingRetirement != null && path.equals(pendingRetirement.path);
    }

    private boolean protectedMemory(MemoryEntry entry) {
        return inFlight != null && entry == inFlight.memory()
            || pendingSettlement != null && entry == pendingSettlement.memory;
    }

    private void maintenanceStep(long now) {
        finishSettlement();
        maintenance.step(now);
        updateMemoryStatus();
    }

    private Response sendHttp(byte[] bytes) {
        HttpURLConnection connection = null;
        try {
            connection = (HttpURLConnection) request.getUrl().openConnection();
            connection.setInstanceFollowRedirects(false);
            connection.setConnectTimeout(limits.timeoutMillis()); connection.setReadTimeout(limits.timeoutMillis());
            connection.setRequestMethod("POST"); connection.setDoOutput(true);
            request.getHeaders().forEach(connection::setRequestProperty);
            connection.setRequestProperty("Content-Type", "application/x-sentry-envelope");
            connection.setFixedLengthStreamingMode(bytes.length);
            try (var output = connection.getOutputStream()) { output.write(bytes); }
            return new Response(connection.getResponseCode(), connection.getHeaderField("X-Sentry-Rate-Limits"), connection.getHeaderField("Retry-After"));
        } catch (IOException | RuntimeException failure) { return new Response(0, null, null); }
        finally { if (connection != null) connection.disconnect(); }
    }
    private void terminal(Path path, String reason) throws IOException {
        if (protectedPath(path) || pendingRetirement != null) return;
        long size = Files.size(path);
        lost++; lastFailure = reason;
        pendingRetirement = new PendingSettlement(path, null, size);
        finishSettlement();
    }

    private void refresh() throws IOException {
        spool.refresh();
        totalsReliable = true;
        updateMemoryStatus();
    }
    private void updateMemoryStatus() {
        memoryPending = memory.size();
        pendingItems = (int)Math.min(Integer.MAX_VALUE, (long)spool.items() + memory.size());
        pendingBytes = memoryBytes > Long.MAX_VALUE - spool.bytes() ? Long.MAX_VALUE : spool.bytes() + memoryBytes;
    }

    private void readState() throws IOException {
        var state = spool.readState();
        try {
            deliveryPolicy.restore(state);
            lost = Math.max(0, Long.parseLong(state.getProperty("lost", "0")));
            accepted = Math.max(0, Long.parseLong(state.getProperty("accepted", "0")));
            lastAccepted = Math.max(0, Long.parseLong(state.getProperty("lastAccepted", "0")));
            lastFailure = state.getProperty("lastFailure", "");
            if (!lastFailure.matches("[A-Z0-9_]{0,80}")) throw new IllegalArgumentException();
        } catch (RuntimeException invalid) { throw new IOException("Invalid state", invalid); }
    }
    private boolean saveState() {
        if (!spool.available()) return false;
        try {
            storageFaults.stateWrite();
            var state = new Properties();
            deliveryPolicy.store(state);
            state.setProperty("lost", Long.toString(lost)); state.setProperty("lastFailure", lastFailure);
            state.setProperty("accepted", Long.toString(accepted)); state.setProperty("lastAccepted", Long.toString(lastAccepted));
            spool.writeState(state);
            return true;
        } catch (IOException failure) { storageFailures++; storageState = "DEGRADED"; lastFailure = "STATE_PERSISTENCE_FAILED"; return false; }
    }
    TelemetryStatus status(long admitted, long rejected, String state, String failure) {
        return new TelemetryStatus(state, admitted, rejected, persisted, attempted, accepted, retries, lost, storageFailures,
            pendingItems, pendingBytes, lastAttempt, lastAccepted, lastFailure.isEmpty() ? failure : lastFailure, storageState, memoryPending, deliveryPolicy.globalDeadline());
    }
    @Override public void flush(long timeout) {
        long deadline = System.nanoTime() + java.util.concurrent.TimeUnit.MILLISECONDS.toNanos(Math.max(0, timeout));
        while (System.nanoTime() < deadline) {
            Delivery delivery;
            synchronized (this) {
                retryOne();
                delivery = inFlight;
                if (delivery == null) return;
            }
            try { delivery.response().get(Math.max(1, deadline - System.nanoTime()), java.util.concurrent.TimeUnit.NANOSECONDS); }
            catch (InterruptedException interrupted) { Thread.currentThread().interrupt(); return; }
            catch (java.util.concurrent.TimeoutException timeoutFailure) { return; }
            catch (java.util.concurrent.ExecutionException | java.util.concurrent.CancellationException ignored) { }
        }
        synchronized (this) { if (inFlight != null && inFlight.response().isDone()) settleDelivery(); }
    }
    @Override public RateLimiter getRateLimiter() { return null; }
    @Override public synchronized void close(boolean flush) { close(); }
    @Override public synchronized void close() {
        if (closed) return;
        closed = true;
        http.shutdown();
        // An active request keeps the process lock until its outcome can be settled.
        boolean interrupted = false;
        while (inFlight != null && !inFlight.response().isDone()) {
            try { inFlight.response().get(); }
            catch (InterruptedException failure) { interrupted = true; }
            catch (java.util.concurrent.ExecutionException | java.util.concurrent.CancellationException finished) { break; }
        }
        if (inFlight != null) settleDelivery();
        finishSettlement();
        maintenance.close();
        if (!memory.isEmpty()) { lost += memory.size(); lastFailure = "UNPERSISTED_SHUTDOWN_LOSS"; memory.clear(); memoryBytes = 0; }
        saveState(); updateMemoryStatus(); spool.close();
        if (interrupted) Thread.currentThread().interrupt();
    }
}
