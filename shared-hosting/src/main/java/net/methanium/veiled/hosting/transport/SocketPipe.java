package net.methanium.veiled.hosting.transport;

import java.io.IOException;
import java.net.Socket;
import java.time.Duration;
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
    public SocketPipe(Socket first, Socket second, Runnable stopped, ScheduledExecutorService deadlines, Executor cleanup) throws IOException {
        this.first = first; this.second = second; this.stopped = stopped;
        this.deadlines = deadlines; this.cleanup = cleanup;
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
        synchronized (writingSince) {
            for (long since : writingSince) {
                if (since != 0 && System.nanoTime()-since > Duration.ofSeconds(30).toNanos()) { expired = true; break; }
            }
        }
        if (expired && !closed.get() && cleanupQueued.compareAndSet(false,true)) {
            // Socket closure and ownership callbacks must not block the shared deadline thread.
            try { cleanup.execute(this::close); }
            catch (RejectedExecutionException failure) { cleanupQueued.set(false); }
        }
    }
    private void forward(Socket from, Socket to, int direction) {
        try {
            var input = from.getInputStream(); var output = to.getOutputStream();
            byte[] buffer = new byte[32*1024]; int count;
            while (!closed.get() && (count = input.read(buffer)) != -1) {
                synchronized (writingSince) { writingSince[direction] = System.nanoTime(); }
                output.write(buffer,0,count); output.flush();
                synchronized (writingSince) { writingSince[direction] = 0; }
            }
        } catch (IOException ignored) { /* Either socket terminates the pair. */ }
        finally { close(); }
    }
    @Override public void close() {
        if (!closed.compareAndSet(false,true)) return;
        try { first.close(); } catch (IOException ignored) {}
        try { second.close(); } catch (IOException ignored) {}
        var scheduled = watchdog.getAndSet(null);
        if (scheduled != null) scheduled.cancel(false);
        workers.shutdownNow(); stopped.run();
    }
}
