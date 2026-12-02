package net.methanium.veiled.relay;

import net.methanium.veiled.hosting.protocol.voice.VoiceCipher;
import net.methanium.veiled.hosting.protocol.voice.VoiceGrant;

import java.io.IOException;
import java.net.*;
import java.security.SecureRandom;
import java.time.Duration;
import java.util.*;
import java.util.concurrent.*;
import java.util.function.BooleanSupplier;
import net.methanium.veiled.hosting.protocol.*;

final class RelayVoiceRouter implements ManagedService {
    private static final class Leg {
        final VoiceGrant grant;
        final VoiceCipher cipher;
        final BooleanSupplier entitled;
        final BooleanSupplier live;
        final Runnable onExhausted;
        Leg other;
        SocketAddress endpoint, candidate;
        byte[] challenge;
        long challengeAt, window;
        int packets;
        Leg(VoiceGrant grant, BooleanSupplier live, BooleanSupplier entitled, Runnable onExhausted) {
            this.grant = grant;
            this.cipher = new VoiceCipher(grant, true);
            this.live = live;
            this.entitled = entitled;
            this.onExhausted = onExhausted;
        }
    }
    private final RelayDatagramTransport transport;
    private final Map<UUID,Leg> legs = new ConcurrentHashMap<>();
    private final ExecutorService receiver = Executors.newSingleThreadExecutor(Thread.ofPlatform().daemon().name("Relay-Voice").factory());
    private final SecureRandom random = new SecureRandom();
    private final RelayTransportPolicy policy;
    private volatile boolean closed;
    private final CompletableFuture<Void> termination=new CompletableFuture<>();
    private final java.util.concurrent.atomic.LongAdder received=new java.util.concurrent.atomic.LongAdder();
    private final java.util.concurrent.atomic.LongAdder authenticated=new java.util.concurrent.atomic.LongAdder();
    private final java.util.concurrent.atomic.LongAdder forwarded=new java.util.concurrent.atomic.LongAdder();
    private final java.util.concurrent.atomic.LongAdder globalLimited=new java.util.concurrent.atomic.LongAdder();
    private final java.util.concurrent.atomic.LongAdder legLimited=new java.util.concurrent.atomic.LongAdder();
    private final java.util.concurrent.atomic.LongAdder oversized=new java.util.concurrent.atomic.LongAdder();
    private final java.util.concurrent.atomic.LongAdder unknownAssociation=new java.util.concurrent.atomic.LongAdder();
    private final java.util.concurrent.atomic.LongAdder stale=new java.util.concurrent.atomic.LongAdder();
    private final java.util.concurrent.atomic.LongAdder invalid=new java.util.concurrent.atomic.LongAdder();
    private final java.util.concurrent.atomic.LongAdder replay=new java.util.concurrent.atomic.LongAdder();
    private final java.util.concurrent.atomic.LongAdder missingEndpoint=new java.util.concurrent.atomic.LongAdder();
    private final java.util.concurrent.atomic.LongAdder remoteUnreachable = new java.util.concurrent.atomic.LongAdder();
    private final java.util.concurrent.atomic.LongAdder exhausted = new java.util.concurrent.atomic.LongAdder();
    record Statistics(long receivedBytes, long authenticatedBytes, long forwardedBytes, long globalLimited,
                      long legLimited, long oversized, long unknownAssociation, long stale,
                      long invalid, long replay, long missingEndpoint, long remoteUnreachable, long exhausted) {}
    Statistics statistics() {
        return new Statistics(received.sum(), authenticated.sum(), forwarded.sum(), globalLimited.sum(),
            legLimited.sum(), oversized.sum(), unknownAssociation.sum(), stale.sum(), invalid.sum(), replay.sum(), missingEndpoint.sum(),
            remoteUnreachable.sum(), exhausted.sum());
    }
    RelayVoiceRouter(RelayConfiguration config) throws SocketException {
        this(config, new JdkRelayDatagramTransport(new InetSocketAddress(config.bindAddress(), config.voicePort())));
    }

    RelayVoiceRouter(RelayConfiguration config, RelayDatagramTransport transport) {
        policy = config.transportPolicy();
        this.transport = transport;
        try {
            receiver.execute(() -> {
                try {
                    receive();
                } catch (RuntimeException | LinkageError failure) {
                    if (!closed) termination.completeExceptionally(failure);
                }
            });
        } catch (RuntimeException failure) {
            transport.close();
            receiver.shutdownNow();
            throw failure;
        }
    }
    synchronized void add(VoiceGrant guest, VoiceGrant host, BooleanSupplier live, BooleanSupplier entitled, Runnable onExhausted) {
        var first = new Leg(guest, live, entitled, onExhausted);
        var second = new Leg(host, live, entitled, onExhausted);
        first.other=second; second.other=first;
        legs.put(guest.association(),first); legs.put(host.association(),second);
    }
    synchronized void remove(VoiceGrant guest, VoiceGrant host) {
        var leg = legs.get(guest.association());
        if (leg != null && leg.grant == guest && leg.other.grant == host) retire(leg);
    }

    private synchronized boolean retire(Leg leg) {
        if (legs.get(leg.grant.association()) != leg || legs.get(leg.other.grant.association()) != leg.other) return false;
        legs.remove(leg.grant.association());
        legs.remove(leg.other.grant.association());
        return true;
    }
    private void receive() {
        byte[] buffer = new byte[VoiceCipher.MAX_DATAGRAM+1];
        long globalAt=System.nanoTime(); int globalPackets=0;
        while (!closed) {
            var packet = new DatagramPacket(buffer,buffer.length);
            try {
                if (transport.receive(packet) == RelayDatagramTransport.Outcome.REMOTE_UNREACHABLE) {
                    remoteUnreachable.increment();
                    continue;
                }
                received.add(packet.getLength());
            }
            catch (IOException failure) { if (!closed) termination.completeExceptionally(failure); return; }
            try {
                long now = System.nanoTime();
                if (now-globalAt >= Duration.ofSeconds(1).toNanos()) { globalAt=now; globalPackets=0; }
                if (++globalPackets > policy.globalVoicePacketsPerSecond()) { globalLimited.increment(); continue; }
                if (packet.getLength() > VoiceCipher.MAX_DATAGRAM) { oversized.increment(); continue; }
                byte[] bytes = Arrays.copyOfRange(packet.getData(),packet.getOffset(),packet.getOffset()+packet.getLength());
                UUID association;
                try { association = VoiceCipher.association(bytes); }
                catch (IOException rejected) { invalid.increment(); continue; }
                Leg leg = legs.get(association);
                if (leg == null) { unknownAssociation.increment(); continue; }
                if (!leg.live.getAsBoolean()) { stale.increment(); continue; }
                byte[] data;
                try { data = leg.cipher.open(bytes); }
                catch (VoiceCipher.ReplayException rejected) { replay.increment(); continue; }
                catch (IOException rejected) { invalid.increment(); continue; }
                authenticated.add(bytes.length);
                if (now-leg.window >= Duration.ofSeconds(1).toNanos()) { leg.window=now; leg.packets=0; }
                if (++leg.packets > policy.voicePacketsPerSecond()) { legLimited.increment(); continue; }
                SocketAddress sender = packet.getSocketAddress();
                if (data.length == 33 && data[0] == 0 && now-leg.challengeAt >= Duration.ofSeconds(1).toNanos()) {
                    byte[] challenge = new byte[33]; random.nextBytes(challenge); challenge[0]=1;
                    System.arraycopy(data,1,challenge,1,16);
                    leg.challenge=challenge; leg.candidate=sender; leg.challengeAt=now;
                    send(leg,challenge,sender);
                } else if (data.length == 33 && data[0] == 2 && leg.challenge != null && sender.equals(leg.candidate)
                        && now-leg.challengeAt < Duration.ofSeconds(5).toNanos()) {
                    data[0]=1;
                    if (java.security.MessageDigest.isEqual(data,leg.challenge)) {
                        leg.endpoint=sender; leg.challenge=null; leg.candidate=null; send(leg,new byte[]{3},sender);
                    }
                } else if (data.length > 1 && data[0] == 4) {
                    if (!sender.equals(leg.endpoint) || leg.other.endpoint == null) { missingEndpoint.increment(); continue; }
                    if (!leg.entitled.getAsBoolean()) { stale.increment(); continue; }
                    if (send(leg.other, data, leg.other.endpoint)) forwarded.add(data.length);
                }
            } catch (IOException failure) {
                if (!closed) termination.completeExceptionally(failure);
                return;
            }
        }
    }
    private boolean send(Leg leg, byte[] payload, SocketAddress target) throws IOException {
        if (legs.get(leg.grant.association()) != leg) return false;
        byte[] bytes;
        try {
            bytes = leg.cipher.seal(payload);
        } catch (VoiceCipher.SequenceExhaustedException failure) {
            if (retire(leg)) {
                exhausted.increment();
                leg.onExhausted.run();
            }
            return false;
        }
        if (transport.send(bytes, target) == RelayDatagramTransport.Outcome.REMOTE_UNREACHABLE) {
            remoteUnreachable.increment();
            return false;
        }
        return true;
    }
    @Override public void awaitLocalStop() throws InterruptedException { ManagedService.awaitTermination(receiver); }

    @Override public void close() { closed=true; transport.close(); legs.clear(); receiver.shutdownNow(); termination.complete(null); }
    @Override public CompletionStage<Void> termination() { return termination; }
    @Override public boolean ready() { return !closed && transport.isOpen() && !termination.isDone(); }
}
