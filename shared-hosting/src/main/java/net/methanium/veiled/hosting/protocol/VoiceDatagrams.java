package net.methanium.veiled.hosting.protocol;

import java.io.IOException;
import java.net.*;
import java.nio.ByteBuffer;
import java.time.Duration;
import java.util.*;
import java.util.concurrent.*;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.function.Consumer;

/** A connected, bounded UDP leg. Only authenticated relay replies can enter its consumer. */
public final class VoiceDatagrams implements AutoCloseable {
    public enum SendOutcome { ACCEPTED, QUEUE_FULL, NOT_READY, CLOSED, TOO_LARGE }
    private record Queued(byte[] data, long at) {}
    private final DatagramSocket socket;
    private final VoiceCipher cipher;
    private final ArrayBlockingQueue<Queued> queue = new ArrayBlockingQueue<>(64);
    private final CompletableFuture<Void> ready = new CompletableFuture<>();
    private final AtomicBoolean closed = new AtomicBoolean();
    private final ExecutorService workers = Executors.newVirtualThreadPerTaskExecutor();
    private final byte[] registration = new byte[33];
    private final Consumer<byte[]> receiver;
    public VoiceDatagrams(VoiceGrant grant, InetSocketAddress relay, Consumer<byte[]> receiver) throws IOException {
        this.receiver = Objects.requireNonNull(receiver);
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
        if (closed.get()) return SendOutcome.CLOSED;
        if (payload.length > VoiceCipher.MAX_PAYLOAD - 1) return SendOutcome.TOO_LARGE;
        if (!ready.isDone() || ready.isCompletedExceptionally()) return SendOutcome.NOT_READY;
        byte[] owned = new byte[payload.length+1]; owned[0] = 4; System.arraycopy(payload,0,owned,1,payload.length);
        return queue.offer(new Queued(owned,System.nanoTime())) ? SendOutcome.ACCEPTED : SendOutcome.QUEUE_FULL;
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
                    if (age>=0 && age<Duration.ofMillis(150).toNanos()) packet(queued.data());
                }
            }
        } catch (IOException | InterruptedException failure) { if (!closed.get()) ready.completeExceptionally(failure); }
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
                catch (IOException invalid) { continue; }
                if (data.length == 33 && data[0] == 1 && Arrays.equals(Arrays.copyOfRange(data,1,17),Arrays.copyOfRange(registration,1,17))) {
                    data[0] = 2;
                    packet(data);
                } else if (data.length == 1 && data[0] == 3) ready.complete(null);
                else if (data.length > 1 && data[0] == 4 && ready.isDone()) receiver.accept(Arrays.copyOfRange(data,1,data.length));
            }
        } catch (IOException | RuntimeException failure) { if (!closed.get()) ready.completeExceptionally(failure); }
        finally { close(); }
    }
    private void packet(byte[] payload) throws IOException {
        byte[] encrypted = cipher.seal(payload); socket.send(new DatagramPacket(encrypted,encrypted.length));
    }
    @Override public void close() {
        if (!closed.compareAndSet(false,true)) return;
        socket.close(); queue.clear(); ready.completeExceptionally(new SocketException("Voice transport closed")); workers.shutdownNow();
    }
}
