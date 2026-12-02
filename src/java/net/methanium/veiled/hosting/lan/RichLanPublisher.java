package net.methanium.veiled.hosting.lan;

import java.io.IOException;
import java.net.*;
import java.util.Arrays;
import java.util.concurrent.*;
import java.util.concurrent.atomic.*;
import net.methanium.veiled.hosting.protocol.lan.*;

public final class RichLanPublisher implements AutoCloseable {
    private final DatagramSocket probes;
    private final MulticastSocket announcements;
    private final int gamePort;
    private final String interfaceName;
    private final AtomicReference<LanListing> listing;
    private final LanKey key;
    private final AtomicBoolean closed = new AtomicBoolean();
    private final ScheduledExecutorService announcer = Executors.newSingleThreadScheduledExecutor(Thread.ofPlatform().daemon().name("Veiled-Rich-LAN-Publisher").factory());
    private final ExecutorService receiver = Executors.newVirtualThreadPerTaskExecutor();

    public RichLanPublisher(LanListing initial, int gamePort) throws IOException {
        this(initial, gamePort, null);
    }
    public RichLanPublisher(LanListing initial, int gamePort, String interfaceName) throws IOException {
        this.gamePort = gamePort; this.interfaceName = interfaceName; key = initial.key(); listing = new AtomicReference<>(initial);
        probes = new DatagramSocket(0);
        MulticastSocket socket = null;
        try { socket = new MulticastSocket(); socket.setTimeToLive(1); announcements = socket; }
        catch (IOException failure) { probes.close(); if (socket != null) socket.close(); throw failure; }
        announcer.scheduleAtFixedRate(this::announce, 0, 2, TimeUnit.SECONDS);
        receiver.execute(this::receive);
    }
    public void snapshot(LanListing next) {
        if (next != null && !next.key().equals(key)) throw new IllegalArgumentException("LAN identity changed");
        listing.set(next);
    }
    private void announce() {
        if (closed.get()) return;
        try {
            var current = listing.get();
            if (current == null) return;
            byte[] bytes = LanListingCodec.listing(LanListingCodec.ANNOUNCE, current, gamePort, probes.getLocalPort(), null);
            var group = InetAddress.getByName(LanProtocol.GROUP);
            for (var network : LanInterfaces.ipv4()) {
                if (interfaceName != null && !interfaceName.isEmpty() && !interfaceName.equals(network.getName())) continue;
                try {
                announcements.setNetworkInterface(network);
                announcements.send(new DatagramPacket(bytes, bytes.length, group, LanProtocol.PORT));
                } catch (IOException failure) { net.methanium.veiled.Veiled.LOGGER.debug("LAN announcement failed on {}", network.getName(), failure); }
            }
        } catch (IOException failure) { net.methanium.veiled.Veiled.LOGGER.debug("LAN announcement failed", failure); }
    }
    private void receive() {
        byte[] bytes = new byte[LanProtocol.MAX_BYTES + 1]; long window = System.nanoTime(); int count = 0;
        while (!closed.get()) try {
            var packet = new DatagramPacket(bytes, bytes.length); probes.receive(packet);
            long now = System.nanoTime(); if (now - window > 1_000_000_000L) { window = now; count = 0; }
            if (++count > 64 || packet.getLength() != LanProtocol.PROBE_BYTES) continue;
            var query = LanListingCodec.decode(Arrays.copyOfRange(packet.getData(), packet.getOffset(), packet.getOffset() + packet.getLength()));
            var current = listing.get();
            if (current == null || query.kind() != LanListingCodec.QUERY || !query.key().equals(current.key())) continue;
            byte[] reply = LanListingCodec.listing(LanListingCodec.REPLY, current, gamePort, probes.getLocalPort(), query.nonce());
            if (reply.length <= packet.getLength()) probes.send(new DatagramPacket(reply, reply.length, packet.getSocketAddress()));
        } catch (IOException | IllegalArgumentException ignored) { }
    }
    @Override public void close() {
        if (closed.compareAndSet(false, true)) { probes.close(); announcements.close(); announcer.shutdownNow(); receiver.shutdownNow(); }
    }
}
