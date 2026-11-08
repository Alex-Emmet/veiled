package net.methanium.veiled.client.hosting;

import java.util.List;
import net.methanium.veiled.hosting.lan.LanDiscovery;
import net.methanium.veiled.hosting.lan.LocalSession;
import net.methanium.veiled.hosting.protocol.HostingProtocol;
import net.methanium.veiled.hosting.transport.OwnedResources;
import net.minecraft.client.Minecraft;

/** Discovery belongs to the title-menu flow, not an individual screen. */
public final class LocalSessionDiscovery implements AutoCloseable {
    private OwnedResources resources;
    private List<LocalSession> sessions = List.of();

    public LocalSessionDiscovery() { refresh(); }
    public List<LocalSession> sessions() { return sessions; }
    public void start() { if (resources == null) refresh(); }

    public void refresh() {
        close();
        var owner = new OwnedResources();
        resources = owner;
        sessions = List.of();
        var compatibility = HostingProtocol.compatibility(net.minecraft.SharedConstants.getCurrentVersion().name());
        PrivateHosting.network().supply(() -> owner.own(new LanDiscovery(compatibility, snapshot ->
            Minecraft.getInstance().execute(() -> {
                if (resources == owner) sessions = snapshot;
            })))).exceptionally(failure -> {
                net.methanium.veiled.Veiled.LOGGER.debug("LAN discovery is unavailable", failure);
                return null;
            });
    }

    @Override public void close() {
        if (resources != null) resources.close();
        resources = null;
    }
}
