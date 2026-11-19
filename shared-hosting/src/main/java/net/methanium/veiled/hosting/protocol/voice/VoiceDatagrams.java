package net.methanium.veiled.hosting.protocol.voice;

import java.io.IOException;
import java.net.*;
import java.nio.ByteBuffer;
import java.time.Duration;
import java.util.*;
import java.util.concurrent.*;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.function.Consumer;
import net.methanium.veiled.hosting.transport.TransportObserver;

/** A connected, bounded UDP leg. Only authenticated relay replies can enter its consumer. */
public final class VoiceDatagrams implements AutoCloseable {
    public enum SendOutcome { ACCEPTED, QUEUE_FULL, NOT_READY, CLOSED, TOO_LARGE }
    private record Queued(byte[] data, long at) {}
    private final DatagramSocket socket;
    private final VoiceCipher cipher;
    private final ArrayBlockingQueue<Queued> queue = new ArrayBlockingQueue<>(64);
    private final Object queueAccounting = new Object();
    private int queuedPackets, queuedBytes;
    private final CompletableFuture<Void> ready = new CompletableFuture<>();
    private final AtomicBoolean closed = new AtomicBoolean();
    private final ExecutorService workers = Executors.newVirtualThreadPerTaskExecutor();
    private final byte[] registration = new byte[33];
    private final Consumer<byte[]> receiver;
    private final TransportObserver observer;
    public VoiceDatagrams(VoiceGrant grant, InetSocketAddress relay, Consumer<byte[]> receiver) throws IOException {
        this(grant, relay, receiver, TransportObserver.NONE);
    }
    public VoiceDatagrams(VoiceGrant grant, InetSocketAddress relay, Consumer<byte[]> receiver, TransportObserver observer) throws IOException {
        this.receiver = Objects.requireNonNull(receiver);
        this.observer = TransportObserver.isolated(Objects.requireNonNull(observer));
        cipher = new VoiceCipher(grant,false);
        socket = new DatagramSocket();
        socket.connect(relay);
        socket.setSoTimeout(1000);
        new java.security.SecureRandom().nextBytes(registration); registration[0] = 0;
        workers.execute(this::receive);
        workers.execute(this::send);
    }
    public CompletableFuture<Void> ready() { return ready.orTimeout(10,TimeUnit.SECONDS); }
    public SendOutcome trySend(byte[] payload) {
        if (closed.get()) return dropped(SendOutcome.CLOSED, TransportObserver.Drop.CLOSED);
        if (payload.length > VoiceCipher.MAX_PAYLOAD - 1) return dropped(SendOutcome.TOO_LARGE, TransportObserver.Drop.TOO_LARGE);
        if (!ready.isDone() || ready.isCompletedExceptionally()) return dropped(SendOutcome.NOT_READY, TransportObserver.Drop.NOT_READY);
        byte[] owned = new byte[payload.length+1]; owned[0] = 4; System.arraycopy(payload,0,owned,1,payload.length);
        synchronized (queueAccounting) {
            if (closed.get()) return dropped(SendOutcome.CLOSED, TransportObserver.Drop.CLOSED);
            if (!queue.offer(new Queued(owned,System.nanoTime()))) return dropped(SendOutcome.QUEUE_FULL, TransportObserver.Drop.QUEUE_FULL);
            queuedPackets++; queuedBytes += owned.length;
            depth();
        }
        return SendOutcome.ACCEPTED;
    }
    private SendOutcome dropped(SendOutcome outcome, TransportObserver.Drop reason) {
        observer.drop(TransportObserver.Direction.OUTBOUND, reason); return outcome;
    }
    private void depth() {
        if (observer == TransportObserver.NONE) return;
        observer.queueDepth(TransportObserver.Direction.OUTBOUND, queuedPackets, queuedBytes);
    }
    private void send() {
        long registered = 0;
        try {
            while (!closed.get()) {
                long now = System.nanoTime();
                if (registered==0 || now - registered >= Duration.ofSeconds(2).toNanos()) { packet(registration); registered = now; }
                Queued queued = queue.poll(100,TimeUnit.MILLISECONDS);
                if (queued != null) {
                    long age=System.nanoTime()-queued.at();
                    synchronized (queueAccounting) {
                        // close() may already have reset accounting for this claimed packet.
                        if (!closed.get()) { queuedPackets--; queuedBytes -= queued.data().length; }
                        depth();
                    }
                    if (age >= 0) observer.queueAge(TransportObserver.Direction.OUTBOUND, age);
                    if (age>=0 && age<Duration.ofMillis(150).toNanos()) packet(queued.data());
                    else observer.drop(TransportObserver.Direction.OUTBOUND, TransportObserver.Drop.EXPIRED);
                }
            }
        } catch (IOException | InterruptedException failure) { if (!closed.get()) { observer.failed(TransportObserver.Direction.OUTBOUND); ready.completeExceptionally(failure); } }
        finally { close(); }
    }
    private void receive() {
        byte[] buffer = new byte[VoiceCipher.MAX_DATAGRAM+1];
        try {
            while (!closed.get()) {
                var packet = new DatagramPacket(buffer,buffer.length);
                try { socket.receive(packet); } catch (SocketTimeoutException idle) { continue; }
                byte[] data;
                try { data = cipher.open(Arrays.copyOfRange(packet.getData(),packet.getOffset(),packet.getOffset()+packet.getLength())); }
                catch (IOException invalid) { observer.drop(TransportObserver.Direction.INBOUND, TransportObserver.Drop.INVALID); continue; }
                if (data.length == 33 && data[0] == 1 && Arrays.equals(Arrays.copyOfRange(data,1,17),Arrays.copyOfRange(registration,1,17))) {
                    data[0] = 2;
                    packet(data);
                } else if (data.length == 1 && data[0] == 3) ready.complete(null);
                else if (data.length > 1 && data[0] == 4 && ready.isDone()) receiver.accept(Arrays.copyOfRange(data,1,data.length));
            }
        } catch (IOException | RuntimeException failure) { if (!closed.get()) { observer.failed(TransportObserver.Direction.INBOUND); ready.completeExceptionally(failure); } }
        finally { close(); }
    }
    private void packet(byte[] payload) throws IOException {
        byte[] encrypted = cipher.seal(payload);
        long started = System.nanoTime();
        socket.send(new DatagramPacket(encrypted,encrypted.length));
        observer.written(TransportObserver.Direction.OUTBOUND, encrypted.length, Math.max(0, System.nanoTime()-started));
    }
    @Override public void close() {
        if (!closed.compareAndSet(false,true)) return;
        socket.close();
        synchronized (queueAccounting) {
            for (int i = 0; i < queuedPackets; i++) observer.drop(TransportObserver.Direction.OUTBOUND, TransportObserver.Drop.CLOSED);
            queue.clear(); queuedPackets = queuedBytes = 0; depth();
        }
        ready.completeExceptionally(new SocketException("Voice transport closed")); workers.shutdownNow();
    }
}
