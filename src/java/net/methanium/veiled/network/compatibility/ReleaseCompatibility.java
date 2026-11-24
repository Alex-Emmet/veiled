package net.methanium.veiled.network.compatibility;

import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.function.Consumer;
import net.fabricmc.fabric.api.networking.v1.PayloadTypeRegistry;
import net.fabricmc.fabric.api.networking.v1.ServerConfigurationConnectionEvents;
import net.fabricmc.fabric.api.networking.v1.ServerConfigurationNetworking;
import net.minecraft.network.chat.Component;
import net.minecraft.network.protocol.Packet;
import net.minecraft.server.network.ConfigurationTask;
import net.minecraft.server.network.ServerConfigurationPacketListenerImpl;

public final class ReleaseCompatibility {
    private static final ConfigurationTask.Type TASK = new ConfigurationTask.Type(ReleaseProtocolPayload.TYPE.id().toString());
    private static final Set<ServerConfigurationPacketListenerImpl> pending = ConcurrentHashMap.newKeySet();

    private ReleaseCompatibility() {}

    public static void registerTypes() {
        PayloadTypeRegistry.clientboundConfiguration().register(ReleaseProtocolPayload.TYPE, ReleaseProtocolPayload.CODEC);
        PayloadTypeRegistry.serverboundConfiguration().register(ReleaseProtocolPayload.TYPE, ReleaseProtocolPayload.CODEC);
    }

    public static void registerServer() {
        ServerConfigurationNetworking.registerGlobalReceiver(ReleaseProtocolPayload.TYPE, (payload, context) -> {
            context.server().execute(() -> {
                if (pending.remove(context.packetListener())) context.packetListener().completeTask(TASK);
                else context.packetListener().disconnect(reason());
            });
        });
        ServerConfigurationConnectionEvents.CONFIGURE.register((handler, server) -> {
            if (!ServerConfigurationNetworking.canSend(handler, ReleaseProtocolPayload.TYPE)) {
                handler.disconnect(reason());
                return;
            }
            handler.addTask(new ConfigurationTask() {
                @Override public void start(Consumer<Packet<?>> sender) {
                    pending.add(handler);
                    sender.accept(ServerConfigurationNetworking.createClientboundPacket(new ReleaseProtocolPayload()));
                }
                @Override public ConfigurationTask.Type type() { return TASK; }
            });
        });
        ServerConfigurationConnectionEvents.DISCONNECT.register((handler, server) -> pending.remove(handler));
    }

    public static Component reason() { return Component.translatable("disconnect.veiled.release_protocol"); }
}
