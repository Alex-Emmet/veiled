package net.methanium.veiled.presentation.journal.storage;

import java.io.BufferedWriter;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardOpenOption;
import java.util.ArrayDeque;
import java.util.List;
import java.util.concurrent.CompletableFuture;

public final class AsyncJournalSink {
    public record Policy(int batches, long bytes, long idleMillis) {
        public Policy {
            if (batches < 1 || bytes < 1 || idleMillis < 1) throw new IllegalArgumentException("journal policy");
        }
        public static Policy defaults() { return new Policy(256, 1024 * 1024, 1000); }
    }
    public record Drain(CompletableFuture<Void> completion, CompletableFuture<Void> workerFinished) {}
    public record Status(Throwable failure, long accepted, long written, long flushed) {}
    public enum AppendResult { ACCEPTED, CLOSED, FAILED }
    private record Batch(long sequence, List<String> lines, long bytes) {}
    @FunctionalInterface interface Opener { BufferedWriter open() throws IOException; }
    private static final java.util.concurrent.ThreadPoolExecutor WORKERS = new java.util.concurrent.ThreadPoolExecutor(
        2, 2, 0, java.util.concurrent.TimeUnit.SECONDS, new java.util.concurrent.ArrayBlockingQueue<>(16),
        Thread.ofPlatform().daemon().name("Veiled-Live-Journal-", 0).factory(),
        new java.util.concurrent.ThreadPoolExecutor.AbortPolicy());
    private final Policy policy;
    private final ArrayDeque<Batch> queue = new ArrayDeque<>();
    private final CompletableFuture<Void> ready = new CompletableFuture<>();
    private final Drain drain = new Drain(new CompletableFuture<>(), new CompletableFuture<>());
    private CompletableFuture<Void> checkpoint;
    private long checkpointSequence;
    private long retainedBytes, accepted, written, flushed;
    private int retainedBatches;
    private boolean finishing;
    private Throwable failure;
    private boolean started;
    private final Opener opener;

    public AsyncJournalSink(Path path) {
        this(() -> {
            Files.createDirectories(path.getParent());
            return Files.newBufferedWriter(path, StandardCharsets.UTF_8, StandardOpenOption.CREATE_NEW, StandardOpenOption.WRITE);
        }, Policy.defaults());
    }
    AsyncJournalSink(Opener opener, Policy policy) { this.opener = opener; this.policy = policy; }
    public synchronized void start() {
        if (started) return;
        started = true;
        try { WORKERS.execute(this::run); }
        catch (RuntimeException rejected) {
            fail(rejected); ready.completeExceptionally(rejected);
            drain.completion().completeExceptionally(rejected); drain.workerFinished().complete(null);
        }
    }
    public CompletableFuture<Void> ready() { return ready; }
    public synchronized Status status() { return new Status(failure, accepted, written, flushed); }
    public synchronized AppendResult append(List<String> lines) {
        if (failure != null) return AppendResult.FAILED;
        if (finishing) return AppendResult.CLOSED;
        var copy = List.copyOf(lines);
        long bytes = copy.stream().mapToLong(line -> line.getBytes(StandardCharsets.UTF_8).length + 1L).sum();
        if (retainedBatches >= policy.batches() || bytes > policy.bytes() - retainedBytes) {
            fail(new IOException("Live journal queue full after flushed sequence " + flushed));
            notifyAll(); return AppendResult.FAILED;
        }
        queue.addLast(new Batch(++accepted, copy, bytes));
        retainedBatches++; retainedBytes += bytes;
        notifyAll(); return AppendResult.ACCEPTED;
    }
    public synchronized CompletableFuture<Void> checkpoint() {
        if (finishing) return drain.completion();
        if (failure != null) return CompletableFuture.failedFuture(failure);
        if (checkpoint == null) checkpoint = new CompletableFuture<>();
        checkpointSequence = accepted;
        notifyAll(); return checkpoint;
    }

    public synchronized Drain finish() { finishing = true; notifyAll(); return drain; }
    private synchronized void fail(Throwable cause) { if (failure == null) failure = cause; }
    private void run() {
        try (var writer = opener.open()) {
            ready.complete(null);
            long lastFlush = System.nanoTime();
            while (true) {
                Batch batch;
                synchronized (this) {
                    if (queue.isEmpty() && !finishing && checkpoint == null) wait(policy.idleMillis());
                    batch = queue.pollFirst();
                }
                if (batch != null) {
                    for (String line : batch.lines()) { writer.write(line); writer.newLine(); }
                    synchronized (this) {
                        written = batch.sequence(); retainedBatches--; retainedBytes -= batch.bytes();
                    }
                }
                CompletableFuture<Void> flushRequest;
                boolean finished;
                synchronized (this) {
                    flushRequest = checkpoint != null && written >= checkpointSequence ? checkpoint : null;
                    if (flushRequest != null) checkpoint = null;
                    finished = finishing && queue.isEmpty();
                }
                if (batch == null || flushRequest != null || finished
                        || System.nanoTime() - lastFlush >= java.util.concurrent.TimeUnit.MILLISECONDS.toNanos(policy.idleMillis())) {
                    try {
                        writer.flush(); lastFlush = System.nanoTime();
                        synchronized (this) { flushed = written; }
                        if (flushRequest != null) flushRequest.complete(null);
                    } catch (Throwable failed) {
                        if (flushRequest != null) flushRequest.completeExceptionally(failed);
                        throw failed;
                    }
                }
                if (finished) break;
            }
        } catch (Throwable failed) {
            if (failed instanceof InterruptedException) Thread.currentThread().interrupt();
            fail(failed); ready.completeExceptionally(failed);
        } finally {
            synchronized (this) {
                queue.clear(); retainedBytes = 0; retainedBatches = 0;
                if (checkpoint != null) checkpoint.completeExceptionally(failure == null ? new IOException("Journal closed") : failure);
                checkpoint = null;
                if (failure == null) drain.completion().complete(null);
                else drain.completion().completeExceptionally(failure);
            }
            drain.workerFinished().complete(null);
        }
    }
}
