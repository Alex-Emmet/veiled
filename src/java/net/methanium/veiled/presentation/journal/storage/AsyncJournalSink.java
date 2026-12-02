package net.methanium.veiled.presentation.journal.storage;

import java.io.BufferedOutputStream;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.OutputStream;
import java.nio.CharBuffer;
import java.nio.charset.CharacterCodingException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardOpenOption;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.List;
import java.util.TreeMap;
import java.util.concurrent.ArrayBlockingQueue;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ThreadPoolExecutor;
import java.util.concurrent.TimeUnit;
import java.util.function.BiConsumer;
import java.util.function.Consumer;

final class AsyncJournalSink<T> {
    record Policy(int batches, long inputBytes, int outputBytes, long idleMillis) {
        Policy {
            if (batches < 1 || inputBytes < 1 || outputBytes < 1 || idleMillis < 1) {
                throw new IllegalArgumentException("journal policy");
            }
        }
        static Policy defaults() { return new Policy(256, 1024 * 1024, 1024 * 1024, 1000); }
    }

    record Drain(CompletableFuture<Void> completion, CompletableFuture<Void> workerFinished,
            CompletableFuture<Void> resourcesReleased) {}
    record Status(Throwable failure, long failedSequence, long accepted, long written, long flushed) {}
    enum AppendResult { ACCEPTED, CLOSED, FAILED }

    static final class FormattingFailure extends RuntimeException {
        FormattingFailure(long sequence, RuntimeException cause) {
            super("Live journal formatting failed at sequence " + sequence, cause);
        }
    }

    private static final class EncodingFailure extends RuntimeException {
        EncodingFailure(long sequence, String reason, Throwable cause) {
            super("Live journal encoding failed at sequence " + sequence + ": " + reason, cause);
        }
    }

    private record Batch<T>(long sequence, T input, long bytes) {}
    @FunctionalInterface interface Opener { OutputStream open() throws IOException; }

    private static final byte[] NEWLINE = System.lineSeparator().getBytes(StandardCharsets.UTF_8);
    private static final ThreadPoolExecutor WORKERS = new ThreadPoolExecutor(
        2, 2, 0, TimeUnit.SECONDS, new ArrayBlockingQueue<>(16),
        Thread.ofPlatform().daemon().name("Veiled-Live-Journal-", 0).factory(),
        new ThreadPoolExecutor.AbortPolicy());

    private final Policy policy;
    private final Opener opener;
    private final BiConsumer<T, Consumer<String>> formatter;
    private final ArrayDeque<Batch<T>> queue = new ArrayDeque<>();
    private final TreeMap<Long, CompletableFuture<Void>> checkpoints = new TreeMap<>();
    private final CompletableFuture<Void> ready = new CompletableFuture<>();
    private final Drain drain = new Drain(new CompletableFuture<>(), new CompletableFuture<>(), new CompletableFuture<>());

    private long retainedBytes, accepted, written, flushed;
    private int retainedBatches;
    private boolean finishing, started;
    private Throwable failure;
    private long failedSequence;
    private record Unreleased(OutputStream stream, Throwable failure) {}
    private volatile Unreleased unreleased;

    AsyncJournalSink(Path path, BiConsumer<T, Consumer<String>> formatter) {
        this(() -> {
            Files.createDirectories(path.getParent());
            return new BufferedOutputStream(Files.newOutputStream(path, StandardOpenOption.CREATE_NEW, StandardOpenOption.WRITE));
        }, Policy.defaults(), formatter);
    }

    AsyncJournalSink(Opener opener, Policy policy, BiConsumer<T, Consumer<String>> formatter) {
        this.opener = opener;
        this.policy = policy;
        this.formatter = formatter;
    }

    synchronized void start() {
        if (started) return;
        started = true;
        try {
            WORKERS.execute(this::run);
        } catch (RuntimeException rejected) {
            settleOutput(rejected, 1);
            closeOutput(null);
        }
    }

    CompletableFuture<Void> ready() { return ready; }
    CompletableFuture<Void> completion() { return drain.completion(); }

    synchronized Status status() { return new Status(failure, failedSequence, accepted, written, flushed); }

    Throwable resourceFailure() {
        var owned = unreleased;
        return owned == null ? null : owned.failure();
    }

    synchronized AppendResult append(T input, long bytes) {
        if (bytes < 1) throw new IllegalArgumentException("journal input reservation");
        if (failure != null) return AppendResult.FAILED;
        if (finishing) return AppendResult.CLOSED;
        if (retainedBatches >= policy.batches() || bytes > policy.inputBytes() - retainedBytes) {
            fail(new IOException("Live journal queue rejected sequence " + (accepted + 1)), accepted + 1);
            notifyAll();
            return AppendResult.FAILED;
        }

        queue.addLast(new Batch<>(++accepted, input, bytes));
        retainedBatches++;
        retainedBytes += bytes;
        notifyAll();
        return AppendResult.ACCEPTED;
    }

    synchronized CompletableFuture<Void> checkpoint() {
        if (failure != null) return CompletableFuture.failedFuture(failure);
        if (flushed >= accepted && ready.isDone()) return CompletableFuture.completedFuture(null);
        if (finishing) return drain.completion();
        var checkpoint = checkpoints.computeIfAbsent(accepted, ignored -> new CompletableFuture<>());
        notifyAll();
        return checkpoint;
    }

    synchronized Drain finish() {
        finishing = true;
        start();
        notifyAll();
        return drain;
    }

    private void run() {
        long boundary = 1;
        OutputStream output = null;
        Throwable outputFailure = null;
        try {
            output = opener.open();
            ready.complete(null);
            long lastFlush = System.nanoTime();
            while (true) {
                Batch<T> batch;
                boolean flush;
                boolean finished;
                synchronized (this) {
                    if (queue.isEmpty() && !finishing && failure == null && checkpoints.isEmpty()) wait(policy.idleMillis());
                    boolean prefixReady = !checkpoints.isEmpty() && checkpoints.firstKey() <= written;
                    batch = prefixReady ? null : queue.pollFirst();
                    flush = batch == null || System.nanoTime() - lastFlush >= TimeUnit.MILLISECONDS.toNanos(policy.idleMillis());
                    finished = (finishing || failure != null) && batch == null && queue.isEmpty();
                }

                if (batch != null) {
                    boundary = batch.sequence();
                    ByteArrayOutputStream encoded;
                    try {
                        encoded = encode(batch);
                    } catch (FormattingFailure | EncodingFailure failed) {
                        try {
                            output.flush();
                            publishFlush();
                        } catch (IOException storage) {
                            storage.addSuppressed(failed);
                            boundary = flushed + 1;
                            throw storage;
                        }
                        throw failed;
                    }
                    try {
                        encoded.writeTo(output);
                    } catch (IOException storage) {
                        boundary = flushed + 1;
                        throw storage;
                    }
                    synchronized (this) {
                        written = batch.sequence();
                        retainedBatches--;
                        retainedBytes -= batch.bytes();
                    }
                }
                if (flush) {
                    boundary = flushed + 1;
                    output.flush();
                    publishFlush();
                    boundary = flushed + 1;
                    lastFlush = System.nanoTime();
                }
                if (finished) break;
            }
        } catch (Throwable failed) {
            if (failed instanceof InterruptedException) Thread.currentThread().interrupt();
            outputFailure = failed;
        } finally {
            try {
                settleOutput(outputFailure, boundary);
            } finally {
                closeOutput(output);
            }
        }
    }

    private ByteArrayOutputStream encode(Batch<T> batch) {
        var encoded = new ByteArrayOutputStream();
        var utf8 = StandardCharsets.UTF_8.newEncoder();
        try {
            formatter.accept(batch.input(), line -> {
                int remaining = policy.outputBytes() - encoded.size() - NEWLINE.length;
                if (line.length() > remaining) throw new EncodingFailure(batch.sequence(), "byte limit exceeded", null);
                try {
                    var bytes = utf8.encode(CharBuffer.wrap(line));
                    if (bytes.remaining() > remaining) throw new EncodingFailure(batch.sequence(), "byte limit exceeded", null);
                    encoded.write(bytes.array(), bytes.arrayOffset() + bytes.position(), bytes.remaining());
                    encoded.writeBytes(NEWLINE);
                } catch (CharacterCodingException malformed) {
                    throw new EncodingFailure(batch.sequence(), "invalid UTF-8 input", malformed);
                }
            });
        } catch (EncodingFailure failure) {
            throw failure;
        } catch (RuntimeException failure) {
            throw new FormattingFailure(batch.sequence(), failure);
        }
        return encoded;
    }

    private void publishFlush() {
        List<CompletableFuture<Void>> completed;
        synchronized (this) {
            flushed = written;
            var prefix = checkpoints.headMap(flushed, true);
            completed = new ArrayList<>(prefix.values());
            prefix.clear();
        }
        completed.forEach(future -> future.complete(null));
    }

    private void fail(Throwable cause, long sequence) {
        if (failure == null || sequence < failedSequence) {
            failure = cause;
            failedSequence = sequence;
        }
    }

    private void settleOutput(Throwable cause, long sequence) {
        List<CompletableFuture<Void>> abandoned;
        Throwable terminal;
        synchronized (this) {
            if (cause != null) fail(cause, sequence);
            terminal = failure;
            queue.clear();
            retainedBytes = 0;
            retainedBatches = 0;
            abandoned = new ArrayList<>(checkpoints.values());
            checkpoints.clear();
        }
        if (terminal == null) {
            drain.completion().complete(null);
        } else {
            ready.completeExceptionally(terminal);
            abandoned.forEach(future -> future.completeExceptionally(terminal));
            drain.completion().completeExceptionally(terminal);
        }
    }

    private void closeOutput(OutputStream output) {
        try {
            if (output != null) output.close();
            drain.resourcesReleased().complete(null);
        } catch (Throwable failure) {
            // OutputStream can mark itself closed before releasing the underlying resource.
            unreleased = new Unreleased(output, failure);
        } finally {
            drain.workerFinished().complete(null);
        }
    }
}
