package net.methanium.veiled.telemetry;

import io.sentry.*;
import io.sentry.transport.ITransport;
import io.sentry.transport.RateLimiter;
import java.io.*;
import java.nio.file.*;
import java.security.MessageDigest;
import java.util.*;

// Storage mutations are serialized; the HTTP worker never owns or mutates outbox files.
final class DurableTransport implements ITransport {
    private final ISerializer serializer;
    private final TelemetryLimits limits;
    private final Path directory;
    private final boolean deliveryEnabled;
    private final TelemetrySpoolStore spool;
    private final java.util.function.LongSupplier nanos;
    private final int scanLimit;
    private final long scanNanos;
    private DirectoryStream<Path> scanStream;
    private Iterator<Path> scanIterator;
    private final LinkedHashMap<Path, DiskEntry> diskEntries = new LinkedHashMap<>();
    private boolean replayBlocked;
    private boolean stateReplacementPending;
    private final NavigableMap<Long, MemoryEntry> memory = new TreeMap<>();
    private long memorySequence;
    private final java.util.function.LongSupplier wallMillis;
    private final TelemetrySpoolMaintenance maintenance;
    private final MaintenanceBudget accountingBudget;
    private boolean totalsReliable;
    private PendingSettlement pendingSettlement;
    private PendingSettlement pendingRetirement;
    private PendingPublication pendingPublication;
    private record PendingPublication(Path path, MemoryEntry memory, boolean newEnvelope) {}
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
    private volatile ShutdownDeadline closeDeadline;
    private final TelemetryHttpSender http;
    void prepareClose(ShutdownDeadline deadline) {
        if (closeDeadline == null) closeDeadline = deadline;
    }

    interface StorageFaults {
        default void stateWrite() throws IOException {}
        default void delete(Path path) throws IOException {}
        default void directoryForce() throws IOException {}
    }
    private StorageFaults storageFaults = new StorageFaults() {};
    synchronized void storageFaults(StorageFaults faults) { storageFaults = java.util.Objects.requireNonNull(faults); }
    private Delivery inFlight;
    private record Delivery(Path path, MemoryEntry memory, java.util.concurrent.Future<TelemetryHttpSender.Response> response) {}
    private record DiskEntry(Path path, SpoolNameCodec.Metadata metadata, DeliveryPriority priority,
            Set<String> categories, RetryDeadline deadline, long bytes) {}

    private static final class MemoryEntry {
        final byte[] bytes;
        final long created;
        final UUID id = UUID.randomUUID();
        final DeliveryPriority priority;
        final Set<String> categories;
        int attempts;
        RetryDeadline deadline;

        MemoryEntry(byte[] bytes, long created, DeliveryPriority priority, Set<String> categories) {
            this.bytes = bytes;
            this.created = created;
            this.priority = priority;
            this.categories = categories;
        }
    }

    DurableTransport(SentryOptions options, RequestDetails request, Path root, TelemetryPolicy policy) {
        this(options, request, root, policy, System::currentTimeMillis, System::nanoTime,
            new MaintenanceBudget(32, 8, 2_000_000));
    }

    DurableTransport(SentryOptions options, RequestDetails request, Path root, TelemetryPolicy policy,
            java.util.function.LongSupplier wallMillis, java.util.function.LongSupplier monotonicNanos,
            MaintenanceBudget budget) {
        this.wallMillis = wallMillis;
        nanos = monotonicNanos;
        scanLimit = budget.entries();
        scanNanos = budget.nanos();
        accountingBudget = budget;
        serializer = options.getSerializer();
        deliveryPolicy = new TelemetryDeliveryPolicy(wallMillis, nanos, () -> java.util.concurrent.ThreadLocalRandom.current().nextLong(500));
        limits = policy.limits();
        http = new TelemetryHttpSender(request, limits.timeoutMillis());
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
                public void failed() { storageFailures++; storageState = "DEGRADED"; lastFailure = "OUTBOX_IO_FAILED"; }
                public void closeFailed() { storageFailures++; }
            });
        acquireStorage();
        accountSpool();
    }

    private void acquireStorage() {
        if (spool.available() || deliveryPolicy.storageBlocked()) return;
        try {
            spool.open();
            if (!spool.available()) {
                spool.close();
                deliveryPolicy.storageFailure();
                storageState = "LOCK_UNAVAILABLE";
                lastFailure = "OUTBOX_LOCK_UNAVAILABLE";
                return;
            }
            storageState = "DURABLE";
            try { spool.forceDirectory(); }
            catch (IOException | UnsupportedOperationException unavailable) {
                spool.disableDirectoryForce();
                storageState = "DEGRADED_DIRECTORY_DURABILITY";
                lastFailure = "DIRECTORY_FORCE_UNAVAILABLE";
                storageFailures++;
            }
            try { readState(); }
            catch (TelemetryDeliveryPolicy.UnsupportedSchema incompatible) {
                replayBlocked = true;
                storageState = "UNSUPPORTED_SPOOL_STATE";
                lastFailure = "UNSUPPORTED_SPOOL_STATE";
            } catch (IOException | IllegalArgumentException corrupt) {
                storageFailures++;
                deliveryPolicy.recoveryCooldown();
                storageState = "DEGRADED_STATE_RECOVERY";
                lastFailure = "CORRUPT_STATE_COOLDOWN";
                try {
                    spool.quarantineState();
                    stateReplacementPending = !saveState();
                } catch (IOException recoveryFailure) {
                    replayBlocked = true;
                    lastFailure = "STATE_QUARANTINE_FAILED";
                }
            }
        } catch (IOException | RuntimeException failure) {
            storageFailures++;
            lastFailure = "PERSISTENCE_FAILED";
            deliveryPolicy.storageFailure();
        }
    }

    @Override public synchronized void send(SentryEnvelope envelope, Hint hint) {
        Object sdkHint = hint == null ? null : io.sentry.util.HintUtils.getSentrySdkHint(hint);
        var export = sdkHint instanceof ExportHint value ? value : null;
        var receipt = export == null
            ? (sdkHint instanceof TelemetryRuntime.PersistenceReceipt value ? value : null)
            : export.persistence();
        boolean durable = false;
        try { durable = persist(envelope, export == null ? SentryRecordProjector.fallbackPriority(envelope, serializer) : export.priority()); }
        finally { if (receipt != null) receipt.completion().complete(durable); }
    }

    private boolean persist(SentryEnvelope envelope, DeliveryPriority priority) {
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
        } catch (Exception failure) {
            lost++;
            lastFailure = "ENCODING_OR_SIZE_FAILED";
            if (totalsReliable) saveState();
            return false;
        }
        var entry = new MemoryEntry(bytes, wallMillis.getAsLong(), priority, TelemetryDeliveryPolicy.categories(envelope));
        acquireStorage();
        if (spool.available() && !replayBlocked && accountSpool()) {
            maintenanceStep(entry.created);
            try {
                if (publish(entry, false)) return spool.directoryForceSupported();
            } catch (TelemetrySpoolStore.PublishedButNotForced failure) {
                storageFailed("DIRECTORY_FORCE_FAILED");
                return false;
            } catch (IOException failure) { storageFailed("PERSISTENCE_FAILED"); }
        }
        if (!fits(priority, memory.size(), memoryBytes, bytes.length) && priority != DeliveryPriority.ROUTINE) {
            var displaced = memory.values().stream().filter(value -> value.priority == DeliveryPriority.ROUTINE && !protectedMemory(value))
                .findFirst().orElse(null);
            if (displaced != null) {
                removeMemory(displaced);
                lost++;
                lastFailure = "ROUTINE_DISPLACED";
            }
        }
        if (!fits(priority, memory.size(), memoryBytes, bytes.length)) {
            lost++; lastFailure = "MEMORY_OUTBOX_FULL";
        } else { memory.put(++memorySequence, entry); memoryBytes += bytes.length; }
        updateMemoryStatus();
        return false;
    }

    private boolean fits(DeliveryPriority priority, int items, long used, int bytes) {
        boolean terminal = priority == DeliveryPriority.TERMINAL;
        int itemLimit = limits.outboxItems() - (terminal ? 0 : 1);
        long byteLimit = limits.outboxBytes() - (terminal ? 0 : limits.itemBytes());
        return items < itemLimit && used <= byteLimit && bytes <= byteLimit - used;
    }

    private boolean publish(MemoryEntry entry, boolean promoting) throws IOException {
        if (pendingPublication != null || !totalsReliable) return false;
        if (!fits(entry.priority, spool.items(), spool.bytes(), entry.bytes.length)) {
            if (entry.priority != DeliveryPriority.ROUTINE && pendingRetirement == null) {
                var routine = diskEntries.values().stream().filter(candidate -> candidate.priority() == DeliveryPriority.ROUTINE
                    && !protectedPath(candidate.path())).min(DISK_ORDER).orElse(null);
                if (routine != null) terminal(routine.path(), "ROUTINE_DISPLACED");
            }
            if (!fits(entry.priority, spool.items(), spool.bytes(), entry.bytes.length)) return false;
        }
        var metadata = SpoolNameCodec.checkpoint(entry.created, entry.id, entry.priority, entry.attempts,
            entry.deadline, wallMillis.getAsLong(), nanos.getAsLong());
        Path path = directory.resolve(metadata.name());
        try { spool.writeAtomic(path, entry.bytes); }
        catch (TelemetrySpoolStore.PublishedButNotForced failure) {
            pendingPublication = new PendingPublication(path, promoting ? entry : null, true);
            remember(new DiskEntry(path, metadata, entry.priority, entry.categories, entry.deadline, entry.bytes.length));
            spool.published(entry.bytes.length);
            updateMemoryStatus();
            throw failure;
        }
        persisted++;
        spool.published(entry.bytes.length);
        remember(new DiskEntry(path, metadata, entry.priority, entry.categories, entry.deadline, entry.bytes.length));
        updateMemoryStatus();
        return true;
    }

    private void removeMemory(MemoryEntry entry) {
        if (memory.values().remove(entry)) memoryBytes -= entry.bytes.length;
    }

    private void promoteOne() {
        if (!spool.available() || replayBlocked || !spool.directoryForceSupported() || deliveryPolicy.storageBlocked()) return;
        var entry = memory.values().stream().filter(candidate -> !protectedMemory(candidate)).min(MEMORY_ORDER).orElse(null);
        if (entry == null) return;
        try {
            if (publish(entry, true)) removeMemory(entry);
        } catch (TelemetrySpoolStore.PublishedButNotForced failure) {
            storageFailed("DIRECTORY_FORCE_FAILED");
        } catch (IOException failure) { storageFailed("PERSISTENCE_FAILED"); }
        updateMemoryStatus();
    }

    private static final Comparator<DiskEntry> DISK_ORDER = Comparator.comparing(DiskEntry::priority)
        .thenComparingLong(entry -> entry.metadata().created()).thenComparing(entry -> entry.metadata().id());
    private static final Comparator<MemoryEntry> MEMORY_ORDER = Comparator.comparing((MemoryEntry entry) -> entry.priority)
        .thenComparingLong(entry -> entry.created).thenComparing(entry -> entry.id);

    private void remember(DiskEntry entry) {
        diskEntries.put(entry.path(), entry);
        if (diskEntries.size() > limits.outboxItems()) {
            long now = nanos.getAsLong();
            var worst = diskEntries.values().stream().filter(candidate -> !protectedPath(candidate.path()))
                .max(Comparator.comparing((DiskEntry candidate) -> !eligible(candidate, now)).thenComparing(DISK_ORDER));
            worst.ifPresent(candidate -> diskEntries.remove(candidate.path()));
        }
    }

    private boolean eligible(DiskEntry entry, long now) {
        return RetryDeadline.remainingNanos(entry.deadline(), now) == 0
            && deliveryPolicy.remainingDelayNanos(entry.categories(), now) == 0
            && !protectedPath(entry.path()) && entry.metadata().attempts() < limits.maxAttempts()
            && !expired(entry.metadata().created(), wallMillis.getAsLong(), limits.retentionMillis());
    }

    private boolean scanDisk() throws IOException {
        if (!spool.available() || replayBlocked) return true;
        if (scanIterator == null) {
            scanStream = Files.newDirectoryStream(directory, "*.env");
            scanIterator = scanStream.iterator();
        }
        long start = nanos.getAsLong();
        int examined = 0;
        while (examined++ < scanLimit && (examined == 1 || nanos.getAsLong() - start < scanNanos)) {
            if (!scanIterator.hasNext()) {
                closeScan();
                return true;
            }
            Path path = scanIterator.next();
            if (diskEntries.containsKey(path) || protectedPath(path) || !Files.isRegularFile(path, LinkOption.NOFOLLOW_LINKS)) continue;
            SpoolNameCodec.Metadata meta;
            try { meta = SpoolNameCodec.decode(path); }
            catch (IllegalArgumentException | ArithmeticException invalid) { continue; }
            if (meta == null) continue;
            byte[] bytes;
            try { bytes = readEnvelope(path); }
            catch (NoSuchFileException missing) { continue; }
            SentryEnvelope envelope;
            try { envelope = bytes.length == 0 || bytes.length > limits.itemBytes()
                ? null : serializer.deserializeEnvelope(new ByteArrayInputStream(bytes)); }
            catch (RuntimeException invalid) { envelope = null; }
            if (envelope == null) {
                terminal(path, "CORRUPT_OUTBOX_ENTRY");
                continue;
            }
            var priority = meta.priority() == null ? SentryRecordProjector.fallbackPriority(envelope, serializer) : meta.priority();
            remember(new DiskEntry(path, meta, priority, TelemetryDeliveryPolicy.categories(envelope),
                meta.deadline(wallMillis.getAsLong(), nanos.getAsLong()), bytes.length));
        }
        return false;
    }

    private byte[] readEnvelope(Path path) throws IOException {
        try (var input = Files.newInputStream(path, LinkOption.NOFOLLOW_LINKS)) {
            return input.readNBytes(limits.itemBytes() + 1);
        }
    }

    private void closeScan() throws IOException {
        try { if (scanStream != null) scanStream.close(); }
        finally { scanStream = null; scanIterator = null; }
    }

    synchronized void retryOne() {
        if (closed) return;
        acquireStorage();
        if (spool.available() && !accountSpool()) return;
        if (inFlight != null && inFlight.response().isDone()) settleDelivery();
        maintenanceStep(wallMillis.getAsLong());
        if (stateReplacementPending) stateReplacementPending = !saveState();
        if (replayBlocked || stateReplacementPending || deliveryPolicy.storageBlocked()) return;
        try {
            boolean completeScan = scanDisk();
            promoteOne();
            ShutdownDeadline shutdown = closeDeadline;
            if (!completeScan || !deliveryEnabled || inFlight != null || pendingSettlement != null
                    || shutdown != null && shutdown.expired()) return;
            long now = nanos.getAsLong();
            var disk = diskEntries.values().stream().filter(entry -> eligible(entry, now)).min(DISK_ORDER).orElse(null);
            var volatileEntry = memory.values().stream().filter(entry -> RetryDeadline.remainingNanos(entry.deadline, now) == 0
                && deliveryPolicy.remainingDelayNanos(entry.categories, now) == 0 && !protectedMemory(entry)
                && entry.attempts < limits.maxAttempts() && !expired(entry.created, wallMillis.getAsLong(), limits.retentionMillis()))
                .min(MEMORY_ORDER).orElse(null);
            if (volatileEntry != null && (disk == null || compare(volatileEntry, disk) < 0)) retryMemory(volatileEntry);
            else if (disk != null) retryDisk(disk);
        } catch (IOException | RuntimeException failure) { storageFailed("OUTBOX_IO_FAILED"); }
    }

    private static int compare(MemoryEntry memory, DiskEntry disk) {
        int priority = memory.priority.compareTo(disk.priority());
        if (priority != 0) return priority;
        int created = Long.compare(memory.created, disk.metadata().created());
        return created == 0 ? memory.id.compareTo(disk.metadata().id()) : created;
    }

    private void retryDisk(DiskEntry disk) throws IOException {
        byte[] bytes;
        try { bytes = readEnvelope(disk.path()); }
        catch (NoSuchFileException missing) {
            diskEntries.remove(disk.path());
            spool.retired(disk.bytes());
            updateMemoryStatus();
            return;
        }
        var meta = disk.metadata();
        var next = deliveryPolicy.backoff(meta.attempts());
        var checkpoint = SpoolNameCodec.checkpoint(meta.created(), meta.id(), disk.priority(), meta.attempts() + 1,
            next, wallMillis.getAsLong(), nanos.getAsLong());
        Path attemptedPath = directory.resolve(checkpoint.name());
        Files.move(disk.path(), attemptedPath, StandardCopyOption.ATOMIC_MOVE);
        diskEntries.remove(disk.path());
        pendingPublication = new PendingPublication(attemptedPath, null, false);
        remember(new DiskEntry(attemptedPath, checkpoint, disk.priority(), disk.categories(), next, disk.bytes()));
        spool.forceDirectory();
        pendingPublication = null;
        beginDelivery(bytes, attemptedPath, null);
    }

    private void retryMemory(MemoryEntry entry) {
        entry.deadline = deliveryPolicy.backoff(entry.attempts++);
        beginDelivery(entry.bytes, null, entry);
        saveState();
    }

    private void beginDelivery(byte[] bytes, Path path, MemoryEntry entry) {
        attempted++; lastAttempt = wallMillis.getAsLong();
        inFlight = new Delivery(path, entry, http.submit(bytes, () -> closeDeadline));
    }

    private void storageFailed(String reason) {
        storageFailures++;
        storageState = "DEGRADED";
        lastFailure = reason;
        deliveryPolicy.storageFailure();
    }

    private void settleDelivery() {
        var delivery = inFlight;
        TelemetryHttpSender.Response response;
        try { response = delivery.response().get(); }
        catch (InterruptedException interrupted) { Thread.currentThread().interrupt(); return; }
        catch (java.util.concurrent.ExecutionException | java.util.concurrent.CancellationException failure) {
            response = TelemetryHttpSender.Response.UNKNOWN;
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
            var disk = diskEntries.get(delivery.path());
            long bytes = disk == null ? 0 : disk.bytes();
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
                    diskEntries.remove(pending.path);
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
        return pendingPublication != null && path.equals(pendingPublication.path())
            || inFlight != null && path.equals(inFlight.path())
            || pendingSettlement != null && path.equals(pendingSettlement.path)
            || pendingRetirement != null && path.equals(pendingRetirement.path);
    }

    private boolean protectedMemory(MemoryEntry entry) {
        return pendingPublication != null && entry == pendingPublication.memory()
            || inFlight != null && entry == inFlight.memory()
            || pendingSettlement != null && entry == pendingSettlement.memory;
    }

    private void confirmPublication() {
        if (pendingPublication != null) {
            try {
                spool.forceDirectory();
                if (pendingPublication.newEnvelope()) persisted++;
                if (pendingPublication.memory() != null) removeMemory(pendingPublication.memory());
                pendingPublication = null;
            }
            catch (IOException | RuntimeException failure) { storageFailed("DIRECTORY_FORCE_FAILED"); }
        }
    }

    private void maintenanceStep(long now) {
        confirmPublication();
        finishSettlement();
        if (!replayBlocked) maintenance.step(now);
        updateMemoryStatus();
    }

    private void terminal(Path path, String reason) throws IOException {
        if (protectedPath(path) || pendingRetirement != null) return;
        long size = Files.size(path);
        lost++; lastFailure = reason;
        pendingRetirement = new PendingSettlement(path, null, size);
        finishSettlement();
    }

    private boolean accountSpool() {
        if (!spool.available()) return false;
        if (totalsReliable) return true;
        try {
            totalsReliable = spool.account(accountingBudget, nanos);
            if (totalsReliable && !replayBlocked
                    && (spool.unfamiliar() || spool.items() > limits.outboxItems() || spool.bytes() > limits.outboxBytes())) {
                storageState = "DEGRADED_SPOOL_CONTENTS";
                lastFailure = "UNFAMILIAR_OR_EXCESS_SPOOL_CONTENTS";
            }
        } catch (IOException | RuntimeException failure) {
            try { spool.closeAccounting(); } catch (IOException closeFailure) { storageFailures++; }
            storageFailed("OUTBOX_ACCOUNTING_FAILED");
        }
        updateMemoryStatus();
        return totalsReliable;
    }
    private void updateMemoryStatus() {
        memoryPending = memory.size();
        int protectedCopy = pendingPublication != null && pendingPublication.memory() != null ? 1 : 0;
        pendingItems = (int)Math.min(Integer.MAX_VALUE, (long)spool.items() + memory.size() - protectedCopy);
        pendingBytes = memoryBytes > Long.MAX_VALUE - spool.physicalBytes() ? Long.MAX_VALUE : spool.physicalBytes() + memoryBytes;
    }

    private void readState() throws IOException {
        try {
            var state = spool.readState();
            long priorLost = Long.parseLong(state.getProperty("lost", "0"));
            long priorAccepted = Long.parseLong(state.getProperty("accepted", "0"));
            long priorLastAccepted = Long.parseLong(state.getProperty("lastAccepted", "0"));
            String priorFailure = state.getProperty("lastFailure", "");
            if (!priorFailure.matches("[A-Z0-9_]{0,80}") || priorLost < 0 || priorAccepted < 0 || priorLastAccepted < 0)
                throw new IllegalArgumentException("Invalid spool counters");
            deliveryPolicy.restore(state);
            lost += priorLost;
            accepted += priorAccepted;
            lastAccepted = Math.max(lastAccepted, priorLastAccepted);
            if (lastFailure.isEmpty()) lastFailure = priorFailure;
        } catch (TelemetryDeliveryPolicy.UnsupportedSchema incompatible) { throw incompatible; }
        catch (RuntimeException invalid) { throw new IOException("Invalid state", invalid); }
    }
    private boolean saveState() {
        if (!spool.available() || replayBlocked) return false;
        try {
            storageFaults.stateWrite();
            var state = new Properties();
            deliveryPolicy.store(state);
            state.setProperty("lost", Long.toString(lost)); state.setProperty("lastFailure", lastFailure);
            state.setProperty("accepted", Long.toString(accepted)); state.setProperty("lastAccepted", Long.toString(lastAccepted));
            spool.writeState(state);
            return true;
        } catch (IOException | RuntimeException failure) { storageFailed("STATE_PERSISTENCE_FAILED"); return false; }
        finally { updateMemoryStatus(); }
    }
    TelemetryStatus status(long admitted, long rejected, String state, String failure) {
        return new TelemetryStatus(state, admitted, rejected, persisted, attempted, accepted, retries, lost, storageFailures,
            pendingItems, pendingBytes, lastAttempt, lastAccepted, lastFailure.isEmpty() ? failure : lastFailure, storageState, memoryPending, deliveryPolicy.globalDeadline());
    }
    @Override public void flush(long timeout) {
        ShutdownDeadline deadline = closeDeadline;
        if (deadline == null) deadline = ShutdownDeadline.afterMillis(Math.max(0, timeout), System::nanoTime);
        while (!deadline.expired()) {
            Delivery delivery;
            synchronized (this) {
                retryOne();
                delivery = inFlight;
                if (delivery == null && (!spool.available() || deliveryPolicy.storageBlocked()
                        || totalsReliable && scanIterator == null)) return;
            }
            if (delivery == null) continue;
            try { delivery.response().get(deadline.remainingNanos(), java.util.concurrent.TimeUnit.NANOSECONDS); }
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
        confirmPublication();
        maintenance.close();
        try { closeScan(); } catch (IOException failure) { storageFailures++; }
        if (!memory.isEmpty()) { lost += memory.size(); lastFailure = "UNPERSISTED_SHUTDOWN_LOSS"; memory.clear(); memoryBytes = 0; }
        pendingPublication = null;
        saveState(); updateMemoryStatus(); spool.close();
        if (interrupted) Thread.currentThread().interrupt();
    }
}
