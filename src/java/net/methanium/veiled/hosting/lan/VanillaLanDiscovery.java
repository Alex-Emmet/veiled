package net.methanium.veiled.hosting.lan;

import java.io.IOException;
import java.net.DatagramPacket;
import java.net.Inet4Address;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.net.MulticastSocket;
import java.util.concurrent.Executors;
import java.util.function.BiConsumer;
import java.util.function.Consumer;

/** Receives bounded Minecraft LAN hints without treating them as authorization. */
public final class VanillaLanDiscovery implements AutoCloseable {
    private final MulticastSocket socket;
    private final java.util.concurrent.ExecutorService worker = Executors.newSingleThreadExecutor(
        Thread.ofPlatform().daemon().name("Veiled-Vanilla-LAN-Discovery").factory());
    private volatile boolean closed;
    private final java.util.Set<String> failedInterfaces = new java.util.LinkedHashSet<>();
    public java.util.Set<String> failedInterfaces() { return java.util.Set.copyOf(failedInterfaces); }

    public VanillaLanDiscovery(BiConsumer<VanillaLanAnnouncementCodec.Announcement, InetSocketAddress> received,
            Consumer<Throwable> failed) throws IOException {
        var interfaces = LanInterfaces.ipv4();
        if (interfaces.isEmpty()) throw new IOException("No eligible IPv4 multicast interface");
        var candidate = new MulticastSocket(null);
        try {
            candidate.setReuseAddress(true);
            candidate.bind(new InetSocketAddress(VanillaLanAnnouncementCodec.PORT));
            var group = new InetSocketAddress(InetAddress.getByName(VanillaLanAnnouncementCodec.GROUP), VanillaLanAnnouncementCodec.PORT);
            int joined = 0;
            for (var network : interfaces) try { candidate.joinGroup(group, network); joined++; }
            catch (IOException failure) { failedInterfaces.add(network.getName()); net.methanium.veiled.Veiled.LOGGER.debug("LAN multicast join failed on {}", network.getName(), failure); }
            if (joined == 0) throw new IOException("Could not join any LAN multicast interface");
            socket = candidate;
        } catch (IOException | RuntimeException failure) { candidate.close(); throw failure; }
        worker.execute(() -> {
            byte[] data = new byte[VanillaLanAnnouncementCodec.MAX_BYTES + 1];
            while (!closed) {
                try {
                    var packet = new DatagramPacket(data, data.length);
                    socket.receive(packet);
                    if (!(packet.getAddress() instanceof Inet4Address)) continue;
                    VanillaLanAnnouncementCodec.decode(packet.getData(), packet.getOffset(), packet.getLength())
                        .ifPresent(value -> received.accept(value, new InetSocketAddress(packet.getAddress(), value.port())));
                } catch (IOException | RuntimeException failure) {
                    if (!closed) failed.accept(failure);
                    return;
                }
            }
        });
    }
    @Override public void close() { closed = true; socket.close(); worker.shutdownNow(); }
}
