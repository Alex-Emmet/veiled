package net.methanium.veiled.hosting.transport;

import java.io.IOException;
import java.net.Socket;
import java.net.SocketTimeoutException;
import java.time.Duration;
import java.util.Objects;
import java.util.concurrent.*;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicReference;

/** Fixed buffers and blocking writes provide backpressure without an unbounded outbound queue. */
public final class SocketPipe implements AutoCloseable {
    private final Socket first, second;
    private final AtomicBoolean closed = new AtomicBoolean();
    private final ExecutorService workers = Executors.newVirtualThreadPerTaskExecutor();
    private final Runnable stopped;
    private final long[] writingSince = new long[2];
    private final ScheduledExecutorService deadlines;
    private final Executor cleanup;
    private final AtomicBoolean started = new AtomicBoolean();
    private final AtomicBoolean cleanupQueued = new AtomicBoolean();
    private final AtomicReference<ScheduledFuture<?>> watchdog = new AtomicReference<>();
    private static final PipeObserver.Direction[] DIRECTIONS = PipeObserver.Direction.values();
    private final PipeObserver observer;
    public SocketPipe(Socket first, Socket second, Runnable stopped, ScheduledExecutorService deadlines, Executor cleanup) throws IOException {
        this(first, second, stopped, deadlines, cleanup, PipeObserver.NONE);
    }
    public SocketPipe(Socket first, Socket second, Runnable stopped, ScheduledExecutorService deadlines, Executor cleanup, PipeObserver observer) throws IOException {
        this.first = first; this.second = second; this.stopped = stopped;
        this.deadlines = deadlines; this.cleanup = cleanup;
        this.observer = PipeObserver.isolated(Objects.requireNonNull(observer));
        first.setSoTimeout(60_000); second.setSoTimeout(60_000);
    }
    public void start() {
        if (!started.compareAndSet(false,true)) throw new IllegalStateException("Pipe already started");
        if (closed.get()) return;
        try {
            var scheduled = deadlines.scheduleAtFixedRate(this::checkDeadline,1,1,TimeUnit.SECONDS);
            watchdog.set(scheduled);
            if (closed.get()) { scheduled.cancel(false); watchdog.compareAndSet(scheduled,null); return; }
            workers.execute(() -> forward(first,second,0)); workers.execute(() -> forward(second,first,1));
        } catch (RejectedExecutionException failure) {
            close();
            throw failure;
        }
    }
    private void checkDeadline() {
        if (closed.get()) return;
        boolean expired = false;
        long[] ages = new long[2];
        synchronized (writingSince) {
            for (int i = 0; i < writingSince.length; i++) {
                if (writingSince[i] != 0) ages[i] = Math.max(0, System.nanoTime() - writingSince[i]);
            }
        }
        for (int i = 0; i < ages.length; i++) {
            if (ages[i] > 0) observer.blocked(DIRECTIONS[i], ages[i]);
            if (ages[i] > Duration.ofSeconds(30).toNanos()) expired = true;
        }
        if (expired && !closed.get() && cleanupQueued.compareAndSet(false,true)) {
            // Socket closure and ownership callbacks must not block the shared deadline thread.
            try { cleanup.execute(() -> close(PipeObserver.CloseReason.WRITE_DEADLINE)); }
            catch (RejectedExecutionException failure) { cleanupQueued.set(false); }
        }
    }
    private void forward(Socket from, Socket to, int direction) {
        try {
            var input = from.getInputStream(); var output = to.getOutputStream();
            byte[] buffer = new byte[32*1024]; int count;
            while (!closed.get() && (count = input.read(buffer)) != -1) {
                long started = System.nanoTime();
                boolean completed = false;
                synchronized (writingSince) { writingSince[direction] = started; }
                try {
                    output.write(buffer,0,count); output.flush(); completed = true;
                } finally {
                    synchronized (writingSince) { writingSince[direction] = 0; }
                    observer.write(DIRECTIONS[direction], count, Math.max(0, System.nanoTime() - started), completed);
                }
            }
            close(PipeObserver.CloseReason.REMOTE_EOF);
        } catch (SocketTimeoutException timeout) { close(PipeObserver.CloseReason.READ_TIMEOUT); }
        catch (IOException failure) { close(PipeObserver.CloseReason.IO_FAILURE); }
        finally { close(); }
    }
    @Override public void close() {
        close(PipeObserver.CloseReason.SHUTDOWN);
    }
    public void close(PipeObserver.CloseReason reason) {
        Objects.requireNonNull(reason);
        if (!closed.compareAndSet(false,true)) return;
        observer.closed(reason);
        try { first.close(); } catch (IOException ignored) {}
        try { second.close(); } catch (IOException ignored) {}
        var scheduled = watchdog.getAndSet(null);
        if (scheduled != null) scheduled.cancel(false);
        workers.shutdownNow(); stopped.run();
    }
}
