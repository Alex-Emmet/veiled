package net.methanium.veiled.hosting.transport;

import java.io.IOException;
import java.net.Socket;
import java.time.Duration;
import java.util.concurrent.*;
import java.util.concurrent.atomic.AtomicBoolean;

/** Fixed buffers and blocking writes provide backpressure without an unbounded outbound queue. */
public final class SocketPipe implements AutoCloseable {
    private final Socket first, second;
    private final AtomicBoolean closed = new AtomicBoolean();
    private final ExecutorService workers = Executors.newVirtualThreadPerTaskExecutor();
    private final Runnable stopped;
    private final long[] writingSince = new long[2];
    private final ScheduledExecutorService watchdog = Executors.newSingleThreadScheduledExecutor(Thread.ofPlatform().daemon().name("Veiled-Pipe-Deadline").factory());
    public SocketPipe(Socket first, Socket second, Runnable stopped) throws IOException {
        this.first = first; this.second = second; this.stopped = stopped;
        first.setSoTimeout(60_000); second.setSoTimeout(60_000);
    }
    public void start() {
        workers.execute(() -> forward(first,second,0)); workers.execute(() -> forward(second,first,1));
        watchdog.scheduleAtFixedRate(() -> {
            synchronized (writingSince) {
                for (long since : writingSince) if (since != 0 && System.nanoTime()-since > Duration.ofSeconds(30).toNanos()) { close(); break; }
            }
        },1,1,TimeUnit.SECONDS);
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
        workers.shutdownNow(); watchdog.shutdownNow(); stopped.run();
    }
}
