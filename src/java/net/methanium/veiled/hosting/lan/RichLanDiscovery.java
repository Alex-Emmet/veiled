package net.methanium.veiled.hosting.lan;

import java.io.IOException;
import java.net.*;
import java.util.*;
import java.util.concurrent.*;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.function.Consumer;
import net.methanium.veiled.hosting.protocol.lan.*;

public final class RichLanDiscovery implements AutoCloseable {
    public record VerifiedEndpoint(InetSocketAddress address, long receivedAt) {}
    public record Target(LanListing listing, List<VerifiedEndpoint> verifiedEndpoints) {
        public Target { verifiedEndpoints = List.copyOf(verifiedEndpoints); }
        public List<InetSocketAddress> endpoints() { return verifiedEndpoints.stream().map(VerifiedEndpoint::address).toList(); }
    }
    private record Probe(LanListingCodec.Packet announcement, InetSocketAddress endpoint, long at) {}
    public record Observation(LanListing listing, InetSocketAddress endpoint, long receivedAt) {}
    private record Metadata(LanListing listing, long at) {}
    private final MulticastSocket multicast;
    private final DatagramSocket probes;
    private final AtomicBoolean closed = new AtomicBoolean();
    private final ExecutorService receivers = Executors.newVirtualThreadPerTaskExecutor();
    private final ScheduledThreadPoolExecutor state = new ScheduledThreadPoolExecutor(1, Thread.ofPlatform().daemon().name("Veiled-Rich-LAN-State").factory());
    private final Semaphore queued = new Semaphore(64);
    private final Map<UUID, Probe> pending = new HashMap<>();
    private final Map<InetSocketAddress, Observation> seen = new HashMap<>();
    private final Map<LanKey, Metadata> metadata = new HashMap<>();
    private final Map<InetSocketAddress, Long> queried = new HashMap<>();
    private final Set<String> interfaceSignature;
    private boolean partial;
    public Set<String> interfaceSignature() { return interfaceSignature; }
    public boolean partial() { return partial; }
    public static Set<String> interfaces() throws IOException {
        var result = new TreeSet<String>();
        for (var network : LanInterfaces.ipv4()) {
            var addresses = java.util.Collections.list(network.getInetAddresses()).stream()
                .filter(address -> address instanceof Inet4Address).map(InetAddress::getHostAddress).sorted().toList();
            result.add(network.getName() + ":" + network.getIndex() + ":" + String.join(",", addresses));
        }
        return Set.copyOf(result);
    }
    private final Consumer<List<Observation>> consumer;
    private final Consumer<Throwable> failure;

    public RichLanDiscovery(Consumer<List<Observation>> consumer, Consumer<Throwable> failure) throws IOException {
        this.consumer = consumer; this.failure = failure;
        interfaceSignature = interfaces();
        multicast = new MulticastSocket(null); DatagramSocket candidate = null;
        try {
            multicast.setReuseAddress(true); multicast.bind(new InetSocketAddress(LanProtocol.PORT));
            var group = new InetSocketAddress(InetAddress.getByName(LanProtocol.GROUP), LanProtocol.PORT);
            int joined = 0;
            for (var network : LanInterfaces.ipv4()) try { multicast.joinGroup(group, network); joined++; }
            catch (IOException ignored) { partial = true; }
            if (joined == 0) throw new IOException("No eligible IPv4 multicast interface");
            candidate = new DatagramSocket(); probes = candidate;
        } catch (IOException openingFailure) { multicast.close(); if (candidate != null) candidate.close(); state.shutdownNow(); receivers.shutdownNow(); throw openingFailure; }
        state.setRemoveOnCancelPolicy(true);
        receivers.execute(() -> receive(multicast, true)); receivers.execute(() -> receive(probes, false));
        state.scheduleAtFixedRate(this::expire, 1, 1, TimeUnit.SECONDS);
    }
    private void receive(DatagramSocket socket, boolean announcement) {
        byte[] bytes = new byte[LanProtocol.MAX_BYTES + 1];
        while (!closed.get()) try {
            var packet = new DatagramPacket(bytes, bytes.length); socket.receive(packet); long at = System.nanoTime();
            if (packet.getLength() > LanProtocol.MAX_BYTES || !queued.tryAcquire()) continue;
            byte[] owned = Arrays.copyOfRange(packet.getData(), packet.getOffset(), packet.getOffset() + packet.getLength());
            var source = (InetSocketAddress) packet.getSocketAddress();
            try { state.execute(() -> { try { process(owned, source, at, announcement); } finally { queued.release(); } }); }
            catch (RejectedExecutionException stopped) { queued.release(); }
        } catch (IOException stopped) { if (!closed.get()) { failure.accept(stopped); close(); } }
    }
    private void process(byte[] bytes, InetSocketAddress source, long at, boolean announcement) {
        if (closed.get()) return;
        try {
            var value = LanListingCodec.decode(bytes);
            if (value.kind() != (announcement ? LanListingCodec.ANNOUNCE : LanListingCodec.REPLY)) return;
            if (announcement) {
                var endpoint = new InetSocketAddress(source.getAddress(), value.probePort());
                if (queried.containsKey(endpoint) && at - queried.get(endpoint) < 1_000_000_000L || pending.size() >= 64 || queried.size() >= 128 && !queried.containsKey(endpoint)) return;
                UUID nonce = UUID.randomUUID(); pending.put(nonce, new Probe(value, endpoint, at)); queried.put(endpoint, at);
                byte[] query = LanListingCodec.query(value.key(), nonce); probes.send(new DatagramPacket(query, query.length, endpoint));
            } else {
                var expected = pending.remove(value.nonce());
                if (expected == null || !expected.endpoint().equals(source) || !expected.announcement().key().equals(value.key())
                        || expected.announcement().gamePort() != value.gamePort() || value.probePort() != source.getPort() || at - expected.at() >= 2_000_000_000L || System.nanoTime() - at >= 6_000_000_000L) return;
                var endpoint = new InetSocketAddress(source.getAddress(), value.gamePort());
                var previous = metadata.get(value.key());
                if (previous != null && previous.listing().revision() == value.listing().revision() && !previous.listing().equals(value.listing())) return;
                if (seen.size() >= 64 && !seen.containsKey(endpoint)) return;
                seen.put(endpoint, new Observation(value.listing(), endpoint, at));
                if (previous == null || previous.listing().revision() < value.listing().revision()
                        || previous.listing().revision() == value.listing().revision() && previous.at() < at)
                    metadata.put(value.key(), new Metadata(value.listing(), at));
                publish();
            }
        } catch (IOException | IllegalArgumentException malformed) { }
    }
    private void expire() {
        long now = System.nanoTime(); pending.values().removeIf(value -> now - value.at() >= 2_000_000_000L);
        queried.values().removeIf(at -> now - at >= 6_000_000_000L);
        if (seen.values().removeIf(value -> now - value.receivedAt() >= 6_000_000_000L)) publish();
    }
    private void publish() {
        var active = seen.values().stream().map(value -> value.listing().key()).collect(java.util.stream.Collectors.toSet());
        metadata.keySet().retainAll(active);
        consumer.accept(seen.values().stream().sorted(Comparator.comparing(value -> value.endpoint().toString())).toList());
    }
    @Override public void close() { if (closed.compareAndSet(false, true)) { multicast.close(); probes.close(); state.shutdownNow(); receivers.shutdownNow(); } }
}
