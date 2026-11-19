package net.methanium.veiled.client.network;

import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import net.fabricmc.fabric.api.client.networking.v1.ClientConfigurationConnectionEvents;
import net.fabricmc.fabric.api.client.networking.v1.ClientConfigurationNetworking;
import net.methanium.veiled.network.compatibility.ReleaseCompatibility;
import net.methanium.veiled.network.compatibility.ReleaseProtocolPayload;
import net.minecraft.client.multiplayer.ClientConfigurationPacketListenerImpl;
import net.minecraft.network.protocol.common.ClientboundDisconnectPacket;

public final class ClientReleaseCompatibility {
    private static final Set<ClientConfigurationPacketListenerImpl> accepted = ConcurrentHashMap.newKeySet();

    private ClientReleaseCompatibility() {}

    public static void register() {
        ClientConfigurationNetworking.registerGlobalReceiver(ReleaseProtocolPayload.TYPE, (payload, context) -> {
            if (!ClientConfigurationNetworking.canSend(ReleaseProtocolPayload.TYPE)) {
                context.responseSender().disconnect(ReleaseCompatibility.reason());
                return;
            }
            accepted.add(context.packetListener());
            context.responseSender().sendPacket(new ReleaseProtocolPayload());
        });
        ClientConfigurationConnectionEvents.COMPLETE.register((handler, client) -> {
            if (!accepted.remove(handler)) handler.handleDisconnect(new ClientboundDisconnectPacket(ReleaseCompatibility.reason()));
        });
        ClientConfigurationConnectionEvents.DISCONNECT.register((handler, client) -> accepted.remove(handler));
    }
}
