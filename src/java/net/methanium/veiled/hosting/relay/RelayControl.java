package net.methanium.veiled.hosting.relay;

import java.io.*;
import java.net.SocketException;
import java.util.concurrent.*;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.function.Consumer;
import javax.net.ssl.SSLSocket;
import net.methanium.veiled.hosting.protocol.*;
import net.methanium.veiled.hosting.transport.TlsClient;

public final class RelayControl implements AutoCloseable {
    private final SSLSocket socket;
    private final ArrayBlockingQueue<RelayFrame> replies = new ArrayBlockingQueue<>(16);
    private final AtomicBoolean closed = new AtomicBoolean();
    private final ArrayBlockingQueue<RelayFrame> outgoing=new ArrayBlockingQueue<>(32);
    private final ExecutorService writer=Executors.newVirtualThreadPerTaskExecutor();
    private final ExecutorService reader = Executors.newVirtualThreadPerTaskExecutor();
    private final ScheduledExecutorService heartbeat = Executors.newSingleThreadScheduledExecutor(Thread.ofPlatform().daemon().name("Veiled-Relay-Heartbeat").factory());
    public RelayControl(String host, int port, Consumer<RelayFrame> events, Runnable stopped) throws IOException {
        socket = TlsClient.connect(host,port); socket.setSoTimeout(30_000);
        writer.execute(() -> {
            try {
                while (!closed.get()) {
                    RelayFrame frame=outgoing.poll(1,TimeUnit.SECONDS);
                    if (frame!=null) HostingProtocol.writeFrame(socket.getOutputStream(),frame.kind(),frame.body());
                }
            } catch (IOException | InterruptedException failure) { /* The reader and writer share one control lifetime. */ }
            finally { close(); }
        });
        reader.execute(() -> {
            try {
                while (!closed.get()) {
                    var frame = HostingProtocol.readFrame(socket.getInputStream());
                    if (frame.kind() == RelayMessages.HEARTBEAT) continue;
                    if (frame.kind() == RelayMessages.OPEN_HOST) events.accept(frame);
                    else if (!replies.offer(frame)) throw new IOException("Relay response capacity reached");
                }
            } catch (IOException | RuntimeException failure) { /* Closing fails any outstanding request. */ }
            finally { close(); stopped.run(); }
        });
        heartbeat.scheduleAtFixedRate(() -> {
            try { send(RelayMessages.HEARTBEAT,out -> {}); }
            catch (IOException failure) { close(); }
        },10,10,TimeUnit.SECONDS);
    }
    public void send(int kind, IOWriter body) throws IOException {
        byte[] encoded = HostingProtocol.encode(body);
        if (closed.get()) throw new SocketException("Relay control closed");
        if (!outgoing.offer(new RelayFrame(kind,encoded))) { close(); throw new IOException("Relay control queue limit"); }
    }
    public synchronized RelayFrame request(int kind, int response, IOWriter body) throws IOException, InterruptedException {
        send(kind,body);
        RelayFrame result = replies.poll(12,TimeUnit.SECONDS);
        if (result == null || result.kind() != response) throw new IOException("Relay request rejected or timed out");
        return result;
    }
    public boolean isClosed() { return closed.get(); }
    @Override public void close() {
        if (!closed.compareAndSet(false,true)) return;
        try { socket.close(); } catch (IOException ignored) {}
        replies.offer(new RelayFrame(RelayMessages.ERROR,new byte[0]));
        outgoing.clear(); reader.shutdownNow(); writer.shutdownNow(); heartbeat.shutdownNow();
    }
}
