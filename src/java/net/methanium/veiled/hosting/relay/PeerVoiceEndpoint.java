package net.methanium.veiled.hosting.relay;

import net.methanium.veiled.hosting.protocol.voice.VoiceCipher;
import net.methanium.veiled.hosting.protocol.voice.VoiceDatagrams;
import net.methanium.veiled.hosting.protocol.voice.VoiceGrant;

import java.io.IOException;
import java.net.*;
import java.util.Arrays;
import java.util.concurrent.*;
import java.util.concurrent.atomic.AtomicBoolean;
import net.methanium.veiled.hosting.protocol.*;

public final class PeerVoiceEndpoint implements AutoCloseable {
    private final DatagramSocket socket;
    private final VoiceDatagrams transport;
    private final ExecutorService receiver=Executors.newVirtualThreadPerTaskExecutor();
    private final AtomicBoolean closed=new AtomicBoolean();
    public PeerVoiceEndpoint(VoiceGrant grant,InetSocketAddress relay,InetSocketAddress svc) throws IOException {
        socket=new DatagramSocket(new InetSocketAddress(svc.getAddress(),0)); socket.connect(svc);
        try {
            transport=new VoiceDatagrams(grant,relay,bytes -> {
                try { socket.send(new DatagramPacket(bytes,bytes.length)); }
                catch (IOException failure) { close(); }
            }, net.methanium.veiled.telemetry.HostingTelemetry.metrics(net.methanium.veiled.telemetry.HostingTelemetry.Component.HOST_VOICE).observer());
        } catch (IOException | RuntimeException failure) { socket.close(); receiver.shutdownNow(); throw failure; }
        receiver.execute(() -> {
            byte[] bytes=new byte[VoiceCipher.MAX_PAYLOAD+1];
            try {
                while (!closed.get()) {
                    var packet=new DatagramPacket(bytes,bytes.length); socket.receive(packet);
                    if (packet.getLength()<=VoiceCipher.MAX_PAYLOAD-1) transport.trySend(Arrays.copyOfRange(packet.getData(),packet.getOffset(),packet.getOffset()+packet.getLength()));
                }
            } catch (IOException failure) { /* Closing the peer wakes its SVC receive loop. */ }
            finally { close(); }
        });
    }
    public CompletableFuture<Void> ready() { return transport.ready(); }
    @Override public void close() { if (closed.compareAndSet(false,true)) { socket.close(); transport.close(); receiver.shutdownNow(); } }
}
