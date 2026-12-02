package net.methanium.veiled.hosting.lan;

import java.io.IOException;
import java.net.DatagramPacket;
import java.net.InetAddress;
import java.net.MulticastSocket;
import java.net.NetworkInterface;
import java.util.List;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicReference;

/** Owns the optional Minecraft-compatible announcement socket. */
public final class VanillaLanAdvertiser implements AutoCloseable {
    private final MulticastSocket socket;
    private final List<NetworkInterface> networks;
    private final InetAddress group;
    private final AtomicReference<byte[]> announcement = new AtomicReference<>();
    private final java.util.Set<String> failedNetworks = new java.util.HashSet<>();
    private final java.util.concurrent.ScheduledExecutorService worker = Executors.newSingleThreadScheduledExecutor(
        Thread.ofPlatform().daemon().name("Veiled-Vanilla-LAN").factory());

    public VanillaLanAdvertiser(String interfaceName) throws IOException {
        networks = LanInterfaces.ipv4().stream().filter(value -> interfaceName == null || interfaceName.isBlank()
            || value.getName().equals(interfaceName)).toList();
        if (networks.isEmpty()) throw new IOException("No eligible IPv4 multicast interface");
        group = InetAddress.getByName(VanillaLanAnnouncementCodec.GROUP);
        socket = new MulticastSocket();
        try { socket.setTimeToLive(1); }
        catch (IOException failure) { socket.close(); throw failure; }
        worker.scheduleAtFixedRate(this::announce, 0, 1500, TimeUnit.MILLISECONDS);
    }
    public void update(VanillaLanAnnouncementCodec.Kind kind, String name, int port, boolean available) {
        announcement.set(available ? VanillaLanAnnouncementCodec.encode(kind, name, port) : null);
    }
    private void announce() {
        var bytes = announcement.get();
        if (bytes == null) return;
        for (var network : networks) try {
            socket.setNetworkInterface(network);
            socket.send(new DatagramPacket(bytes, bytes.length, group, VanillaLanAnnouncementCodec.PORT));
            if (failedNetworks.remove(network.getName()))
                net.methanium.veiled.Veiled.LOGGER.info("LAN announcements resumed on {}", network.getName());
        } catch (IOException failure) {
            if (failedNetworks.add(network.getName()))
                net.methanium.veiled.Veiled.LOGGER.warn("LAN announcements unavailable on {}", network.getName(), failure);
        }
    }
    @Override public void close() { announcement.set(null); worker.shutdownNow(); socket.close(); }
}
