package net.methanium.veiled.telemetry;

import io.sentry.*;
import io.sentry.transport.ITransport;
import io.sentry.transport.RateLimiter;
import java.io.*;
import java.net.HttpURLConnection;
import java.nio.ByteBuffer;
import java.nio.channels.FileChannel;
import java.nio.channels.FileLock;
import java.nio.file.*;
import java.security.MessageDigest;
import java.time.ZonedDateTime;
import java.time.format.DateTimeFormatter;
import java.util.*;
import java.util.concurrent.ThreadLocalRandom;

// Storage mutations are serialized; the HTTP worker never owns or mutates outbox files.
final class DurableTransport implements ITransport {
    private final ISerializer serializer;
    private final RequestDetails request;
    private final TelemetryLimits limits;
    private final Path directory;
    private final boolean deliveryEnabled;
    private FileChannel lockChannel;
    private FileLock lock;
    private final NavigableMap<Long, MemoryEntry> memory = new TreeMap<>();
    private long memorySequence, memoryCursor;
    private final java.util.function.LongSupplier wallMillis, monotonicNanos;
    private final MaintenanceBudget maintenanceBudget;
    private DirectoryStream<Path> maintenanceStream;
    private Iterator<Path> maintenanceIterator;
    private int diskItems;
    private long diskBytes;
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
    private volatile long rateDeadline;
    private final Map<String, Long> categoryDeadlines = new HashMap<>();
    private static final Set<String> CATEGORIES = Set.of("error", "transaction", "attachment", "session", "profile",
        "replay", "monitor", "default", "internal", "log_item", "trace_metric", "span");
    private boolean closed;
    private boolean directoryForceSupported = true;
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
        this.wallMillis = wallMillis; this.monotonicNanos = monotonicNanos; maintenanceBudget = budget;
        serializer = options.getSerializer(); this.request = request; limits = policy.limits();
        deliveryEnabled = !policy.dsn().isEmpty();
        try {
            var digest = MessageDigest.getInstance("SHA-256").digest(policy.dsn().getBytes(java.nio.charset.StandardCharsets.UTF_8));
            directory = root.resolve(HexFormat.of().formatHex(digest, 0, 12));
        } catch (java.security.NoSuchAlgorithmException failure) { throw new IllegalStateException(failure); }
        try {
            Files.createDirectories(directory);
            if (Files.isSymbolicLink(directory)) throw new IOException("Symlink outbox");
            lockChannel = FileChannel.open(directory.resolve("owner.lock"), StandardOpenOption.CREATE, StandardOpenOption.WRITE, LinkOption.NOFOLLOW_LINKS);
            try { lock = lockChannel.tryLock(); } catch (java.nio.channels.OverlappingFileLockException ignored) { }
            if (lock == null) { storageState = "LOCK_UNAVAILABLE"; lastFailure = "OUTBOX_LOCK_UNAVAILABLE"; }
            else {
                storageState = "DURABLE";
                try { forceDirectory(); }
                catch (IOException | UnsupportedOperationException unavailable) {
                    directoryForceSupported = false;
                    storageState = "DEGRADED_DIRECTORY_DURABILITY";
                    lastFailure = "DIRECTORY_FORCE_UNAVAILABLE";
                    storageFailures++;
                }
                readState(); refresh();
            }
        } catch (IOException | RuntimeException failure) { storageFailures++; lastFailure = "PERSISTENCE_FAILED"; releaseLock(); }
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
        if (lock != null) {
            try {
                maintenanceStep(wallMillis.getAsLong());
                refresh();
                if (pendingItems >= itemLimit || bytes.length > byteLimit - Math.min(pendingBytes, byteLimit)) {
                    lost++; lastFailure = "OUTBOX_FULL"; saveState(); return false;
                }
                String name = wallMillis.getAsLong() + "-" + UUID.randomUUID() + "-0-0.env";
                try { writeAtomic(directory.resolve(name), bytes); }
                catch (PublishedButNotForced failure) {
                    storageFailures++; storageState = "DEGRADED"; lastFailure = "DIRECTORY_FORCE_FAILED";
                    try { refresh(); } catch (IOException ignored) { storageFailures++; }
                    return false;
                }
                persisted++; refresh(); return directoryForceSupported;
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
                || wallMillis.getAsLong() < rateDeadline) return;
        for (var entry : memory.values()) {
            try {
                if (entry.deadline <= wallMillis.getAsLong() && limitedUntil(entry.bytes) <= wallMillis.getAsLong()) {
                    retryMemory(entry); return;
                }
            } catch (IOException | RuntimeException invalid) {
                memory.values().remove(entry); memoryBytes -= entry.bytes.length;
                lost++; lastFailure = "CORRUPT_MEMORY_ENTRY"; updateMemoryStatus(); return;
            }
        }
        if (lock == null) return;
        try {
            for (Path path : entries()) {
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
                if (limitedUntil(bytes) > wallMillis.getAsLong()) continue;
                String prefix = String.join("-", Arrays.copyOfRange(parts, 0, 6));
                long next = backoff(attempts);
                Path attemptedPath = path.resolveSibling(prefix + "-" + (attempts + 1) + "-" + next + ".env");
                Files.move(path, attemptedPath, StandardCopyOption.ATOMIC_MOVE);
                forceDirectory();
                beginDelivery(bytes, attemptedPath, null);
                refresh(); return;
            }
        } catch (IOException | RuntimeException failure) { storageFailures++; storageState = "DEGRADED"; lastFailure = "OUTBOX_IO_FAILED"; rateDeadline = Math.max(rateDeadline, wallMillis.getAsLong() + 5000); }
    }

    private void retryMemory(MemoryEntry entry) {
        if (entry.deadline > wallMillis.getAsLong()) return;
        if (expired(entry.created, wallMillis.getAsLong(), limits.retentionMillis()) || entry.attempts >= limits.maxAttempts()) {
            lost++; lastFailure = "UNPERSISTED_EXPIRED"; memory.values().remove(entry); memoryBytes -= entry.bytes.length;
        } else {
            entry.deadline = backoff(entry.attempts++);
            beginDelivery(entry.bytes, null, entry);
        }
        saveState(); updateMemoryStatus();
    }

    private long backoff(int attempts) {
        return wallMillis.getAsLong() + Math.min(300000L, 1000L << Math.min(attempts, 8)) + ThreadLocalRandom.current().nextLong(500);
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
        String rate = response.rateLimits();
        if (rate != null) for (String limit : rate.split(",")) {
            try {
                String[] fields = limit.trim().split(":", -1);
                if (fields.length < 2) continue;
                long until = deadline(Double.parseDouble(fields[0]));
                if (fields[1].isEmpty()) rateDeadline = Math.max(rateDeadline, until);
                else for (var category : fields[1].split(";")) {
                    if (CATEGORIES.contains(category)) categoryDeadlines.merge(category, until, Math::max);
                }
            }
            catch (RuntimeException ignored) { }
        }
        if (code == 429 && rate == null) {
            long until;
            try { until = deadline(Double.parseDouble(response.retryAfter())); }
            catch (RuntimeException invalid) {
                try { until = ZonedDateTime.parse(response.retryAfter(), DateTimeFormatter.RFC_1123_DATE_TIME).toInstant().toEpochMilli(); }
                catch (RuntimeException ignored) { until = wallMillis.getAsLong() + 60000; }
            }
            rateDeadline = Math.max(rateDeadline, until);
        }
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
                if (lock != null && !saveState()) return false;
                pending.stateSaved = true;
            }
            if (!pending.deleted) {
                if (pending.path != null) {
                    storageFaults.delete(pending.path);
                    Files.deleteIfExists(pending.path);
                    diskItems = Math.max(0, diskItems - 1);
                    diskBytes = Math.max(0, diskBytes - pending.bytes);
                }
                if (pending.memory != null && memory.values().remove(pending.memory)) memoryBytes -= pending.memory.bytes.length;
                pending.deleted = true;
            }
            if (pending.path != null) forceDirectory();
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
        long start = monotonicNanos.getAsLong();
        int examined = 0, deleted = 0;
        while (examined < maintenanceBudget.entries() && deleted < maintenanceBudget.deletions()
                && monotonicNanos.getAsLong() - start < maintenanceBudget.nanos()) {
            var next = memory.higherEntry(memoryCursor);
            if (next == null) { memoryCursor = 0; break; }
            memoryCursor = next.getKey(); examined++;
            var entry = next.getValue();
            if (!protectedMemory(entry) && (expired(entry.created, now, limits.retentionMillis())
                    || entry.attempts >= limits.maxAttempts())) {
                memory.remove(next.getKey()); memoryBytes -= entry.bytes.length;
                lost++; lastFailure = "UNPERSISTED_EXPIRED"; deleted++;
            }
        }
        if (lock != null) try {
            if (maintenanceIterator == null) {
                maintenanceStream = Files.newDirectoryStream(directory);
                maintenanceIterator = maintenanceStream.iterator();
            }
            while (examined < maintenanceBudget.entries() && deleted < maintenanceBudget.deletions()
                    && monotonicNanos.getAsLong() - start < maintenanceBudget.nanos()) {
                if (!maintenanceIterator.hasNext()) { closeMaintenance(); break; }
                Path path = maintenanceIterator.next(); examined++;
                if (!path.getFileName().toString().endsWith(".env") || protectedPath(path)) continue;
                try {
                    var attributes = Files.readAttributes(path, java.nio.file.attribute.BasicFileAttributes.class, LinkOption.NOFOLLOW_LINKS);
                    if (!attributes.isRegularFile()) continue;
                    String[] parts = path.getFileName().toString().replaceFirst("\\.env$", "").split("-");
                    boolean retire;
                    try {
                        if (parts.length != 7 && parts.length != 8) throw new IllegalArgumentException();
                        long created = Long.parseLong(parts[0]);
                        UUID.fromString(String.join("-", Arrays.copyOfRange(parts, 1, 6)));
                        int attempts = Integer.parseInt(parts[6]);
                        long deadline = parts.length == 8 ? Long.parseLong(parts[7]) : 0;
                        if (created < 0 || attempts < 0 || deadline < 0) throw new IllegalArgumentException();
                        retire = expired(created, now, limits.retentionMillis()) || attempts >= limits.maxAttempts();
                    } catch (RuntimeException invalid) { retire = true; }
                    if (retire && pendingRetirement == null) {
                        lost++; lastFailure = "EXPIRED_OR_EVICTED";
                        pendingRetirement = new PendingSettlement(path, null, attributes.size());
                        finishSettlement(); deleted++;
                    }
                } catch (NoSuchFileException missing) { totalsReliable = false; }
            }
        } catch (IOException | RuntimeException failure) {
            closeMaintenance(); storageFailures++; storageState = "DEGRADED"; lastFailure = "OUTBOX_IO_FAILED";
        }
        updateMemoryStatus();
    }

    private void closeMaintenance() {
        if (maintenanceStream != null) try { maintenanceStream.close(); }
        catch (IOException failure) { storageFailures++; }
        maintenanceStream = null; maintenanceIterator = null;
    }

    private long limitedUntil(byte[] bytes) throws IOException {
        var envelope = serializer.deserializeEnvelope(new ByteArrayInputStream(bytes));
        if (envelope == null) throw new IOException("Invalid envelope");
        long until = rateDeadline;
        for (var item : envelope.getItems()) {
            String category = switch (item.getHeader().getType()) {
                case Event -> "error";
                case Transaction -> "transaction";
                case Attachment -> "attachment";
                case Session -> "session";
                case Profile, ProfileChunk -> "profile";
                case ReplayEvent, ReplayRecording, ReplayVideo -> "replay";
                case CheckIn -> "monitor";
                case Log -> "log_item";
                case TraceMetric -> "trace_metric";
                case Span -> "span";
                case ClientReport -> "internal";
                case UserFeedback, Feedback -> "default";
                case Unknown -> "unknown";
            };
            until = Math.max(until, categoryDeadlines.getOrDefault(category, 0L));
        }
        return until;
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
    private long deadline(double seconds) {
        if (!Double.isFinite(seconds) || seconds < 0) throw new IllegalArgumentException();
        return wallMillis.getAsLong() + (long)(Math.min(seconds, 86400 * 7) * 1000);
    }
    private void terminal(Path path, String reason) throws IOException {
        if (protectedPath(path) || pendingRetirement != null) return;
        long size = Files.size(path);
        lost++; lastFailure = reason;
        pendingRetirement = new PendingSettlement(path, null, size);
        finishSettlement();
    }

    private List<Path> entries() throws IOException {
        var oldest = new PriorityQueue<Path>(Comparator.reverseOrder());
        try (var stream = Files.newDirectoryStream(directory, "*.env")) {
            for (Path path : stream) {
                oldest.add(path);
                if (oldest.size() > limits.outboxItems()) oldest.remove();
            }
        }
        var result = new ArrayList<>(oldest); result.sort(Comparator.naturalOrder()); return result;
    }
    private void refresh() throws IOException {
        int count = 0; long bytes = 0;
        try (var stream = Files.newDirectoryStream(directory, "*.env")) {
            for (var path : stream) {
                if (count < Integer.MAX_VALUE) count++;
                var attributes = Files.readAttributes(path, java.nio.file.attribute.BasicFileAttributes.class, LinkOption.NOFOLLOW_LINKS);
                if (attributes.isRegularFile()) bytes = attributes.size() > Long.MAX_VALUE - bytes ? Long.MAX_VALUE : bytes + attributes.size();
            }
        }
        diskItems = count; diskBytes = bytes; totalsReliable = true;
        updateMemoryStatus();
    }
    private void updateMemoryStatus() {
        memoryPending = memory.size();
        pendingItems = (int)Math.min(Integer.MAX_VALUE, (long)diskItems + memory.size());
        pendingBytes = memoryBytes > Long.MAX_VALUE - diskBytes ? Long.MAX_VALUE : diskBytes + memoryBytes;
    }

    private void writeAtomic(Path target, byte[] bytes) throws IOException {
        Path temporary = Files.createTempFile(directory, "pending-", ".tmp");
        try {
            try (var channel = FileChannel.open(temporary, StandardOpenOption.WRITE, LinkOption.NOFOLLOW_LINKS)) {
                var buffer = ByteBuffer.wrap(bytes); while (buffer.hasRemaining()) channel.write(buffer); channel.force(true);
            }
            Files.move(temporary, target, StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING);
            try { forceDirectory(); } catch (IOException failure) { throw new PublishedButNotForced(failure); }
        } finally { Files.deleteIfExists(temporary); }
    }
    private static final class PublishedButNotForced extends IOException {
        PublishedButNotForced(IOException cause) { super(cause); }
    }
    private void forceDirectory() throws IOException {
        storageFaults.directoryForce();
        if (!directoryForceSupported) return;
        try (var channel = FileChannel.open(directory, StandardOpenOption.READ)) { channel.force(true); }
    }
    private void readState() throws IOException {
        Path path = directory.resolve("state.properties");
        if (!Files.exists(path, LinkOption.NOFOLLOW_LINKS)) return;
        if (!Files.isRegularFile(path, LinkOption.NOFOLLOW_LINKS) || Files.size(path) > 4096) throw new IOException("Invalid state");
        var state = new Properties();
        try (var input = Files.newInputStream(path, LinkOption.NOFOLLOW_LINKS)) { state.load(input); }
        try {
            rateDeadline = Math.max(0, Long.parseLong(state.getProperty("rateDeadline", "0")));
            for (var category : CATEGORIES) {
                long until = Long.parseLong(state.getProperty("rate." + category, "0"));
                if (until < 0) throw new IllegalArgumentException("Invalid category limit");
                if (until > 0) categoryDeadlines.put(category, until);
            }
            lost = Math.max(0, Long.parseLong(state.getProperty("lost", "0")));
            accepted = Math.max(0, Long.parseLong(state.getProperty("accepted", "0")));
            lastAccepted = Math.max(0, Long.parseLong(state.getProperty("lastAccepted", "0")));
            lastFailure = state.getProperty("lastFailure", "");
            if (!lastFailure.matches("[A-Z0-9_]{0,80}")) throw new IllegalArgumentException();
        } catch (RuntimeException invalid) { throw new IOException("Invalid state", invalid); }
    }
    private boolean saveState() {
        if (lock == null) return false;
        try {
            storageFaults.stateWrite();
            var state = new Properties(); state.setProperty("rateDeadline", Long.toString(rateDeadline));
            categoryDeadlines.forEach((category, until) -> state.setProperty("rate." + category, Long.toString(until)));
            state.setProperty("lost", Long.toString(lost)); state.setProperty("lastFailure", lastFailure);
            state.setProperty("accepted", Long.toString(accepted)); state.setProperty("lastAccepted", Long.toString(lastAccepted));
            var output = new ByteArrayOutputStream(); state.store(output, null); writeAtomic(directory.resolve("state.properties"), output.toByteArray());
            return true;
        } catch (IOException failure) { storageFailures++; storageState = "DEGRADED"; lastFailure = "STATE_PERSISTENCE_FAILED"; return false; }
    }
    TelemetryStatus status(long admitted, long rejected, String state, String failure) {
        return new TelemetryStatus(state, admitted, rejected, persisted, attempted, accepted, retries, lost, storageFailures,
            pendingItems, pendingBytes, lastAttempt, lastAccepted, lastFailure.isEmpty() ? failure : lastFailure, storageState, memoryPending, rateDeadline);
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
        closeMaintenance();
        if (!memory.isEmpty()) { lost += memory.size(); lastFailure = "UNPERSISTED_SHUTDOWN_LOSS"; memory.clear(); memoryBytes = 0; }
        saveState(); updateMemoryStatus(); releaseLock();
        if (interrupted) Thread.currentThread().interrupt();
    }
    private void releaseLock() {
        try { if (lock != null) lock.release(); } catch (IOException ignored) { storageFailures++; }
        try { if (lockChannel != null) lockChannel.close(); } catch (IOException ignored) { storageFailures++; }
        lock = null; lockChannel = null;
    }
}
