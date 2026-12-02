package net.methanium.veiled.client.hosting;

import java.time.Instant;
import java.util.concurrent.TimeUnit;
import net.methanium.veiled.client.VeiledServerConnection;
import net.methanium.veiled.hosting.protocol.lan.*;
import net.methanium.veiled.hosting.protocol.session.SessionDescriptor;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.screens.TitleScreen;

public final class LocalJoinController implements AutoCloseable {
    private final TitleScreen screen;
    private final LocalSessionDiscovery discovery;
    private final java.util.Map<LanKey, java.net.InetSocketAddress> selectedEndpoints = new java.util.HashMap<>();
    private long generation;
    private boolean handedOff;
    public LocalJoinController(TitleScreen screen, LocalSessionDiscovery discovery) { this.screen = screen; this.discovery = discovery; }
    public void join(LanKey key) {
        var client = Minecraft.getInstance();
        if (PrivateHosting.busy() || !client.allowsMultiplayer()) return;
        var target = discovery.richTargets().stream().filter(value -> value.listing().key().equals(key)).findFirst().orElse(null);
        if (target == null) return;
        long attempt = ++generation;
        var listing = target.listing();
        var endpoint = selectedEndpoints.get(key);
        if (endpoint == null || !target.endpoints().contains(endpoint)) {
            endpoint = target.endpoints().getFirst(); selectedEndpoints.put(key, endpoint);
        }
        var selectedEndpoint = endpoint;
        long receivedAt = target.verifiedEndpoints().stream().filter(value -> value.address().equals(selectedEndpoint))
            .findFirst().orElseThrow().receivedAt();
        long remaining = Math.max(0, TimeUnit.SECONDS.toNanos(6) - (System.nanoTime() - receivedAt));
        if (remaining == 0) return;
        if (listing.route() instanceof LanRoute.Managed managed) {
            var descriptor = new SessionDescriptor(managed.session(), listing.hostName(), listing.compatibility(), listing.readiness(),
                listing.mapName().orElseThrow(), managed.archiveSha256(), listing.acceptingNewConnections(), Instant.now().plusNanos(remaining));
            PrivateHosting.join(screen, null, descriptor, endpoint,
                () -> generation == attempt && client.gui.screen() == screen, () -> handedOff = true);
        } else {
            handedOff = true;
            try { VeiledServerConnection.joinEndpoint(screen, listing.hostName(), endpoint); }
            catch (RuntimeException failure) {
                handedOff = false; generation++;
                client.gui.setScreen(new net.minecraft.client.gui.screens.DisconnectedScreen(screen,
                    net.minecraft.network.chat.Component.translatable("connect.failed"),
                    net.minecraft.network.chat.Component.translatable("hosting.veiled.join_failed")));
            }
        }
    }
    @Override public void close() { if (!handedOff) generation++; }
}
