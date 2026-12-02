package net.methanium.veiled.client.network;

import net.fabricmc.fabric.api.client.networking.v1.ClientPlayNetworking;
import net.methanium.veiled.client.session.ClientRoomSession;
import net.methanium.veiled.debug.performance.PerformanceStage;
import net.minecraft.network.Connection;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;

public final class ClientPayloadDispatch {
    private ClientPayloadDispatch() {}

    public static <T extends CustomPacketPayload> void register(CustomPacketPayload.Type<T> type,
            ClientPlayNetworking.PlayPayloadHandler<T> receiver) {
        register(type, PerformanceStage.CLIENT_ROOM_PACKET_APPLY, receiver);
    }

    public static <T extends net.minecraft.network.protocol.common.custom.CustomPacketPayload> void register(
            net.minecraft.network.protocol.common.custom.CustomPacketPayload.Type<T> type,
            net.methanium.veiled.debug.performance.PerformanceStage stage, ClientPlayNetworking.PlayPayloadHandler<T> receiver) {
        ClientPlayNetworking.registerGlobalReceiver(type, (payload, context) -> {
            // This boundary is the Fabric payload callback, not socket receipt or packet decode.
            long received = System.nanoTime();
            count(net.methanium.veiled.debug.performance.PerformanceCounter.CLIENT_PACKETS_RECEIVED);
            var source = context.player().connection.getConnection();
            var owner = ClientRoomSession.token(source);
            context.client().execute(() -> applyOwned(owner, source, () -> {
                long applied = System.nanoTime();
                try { net.methanium.veiled.debug.performance.PerformanceRegistry.shared.recordApplyWait(stage, applied - received); }
                catch (RuntimeException | LinkageError ignored) { }
                try {
                    receiver.receive(payload, context);
                    count(net.methanium.veiled.debug.performance.PerformanceCounter.CLIENT_PACKET_HANDLERS_COMPLETED);
                } catch (RuntimeException | Error failure) {
                    count(net.methanium.veiled.debug.performance.PerformanceCounter.CLIENT_PACKET_HANDLERS_FAILED);
                    throw failure;
                } finally {
                    try { net.methanium.veiled.debug.performance.PerformanceRegistry.shared.record(stage, System.nanoTime() - applied); }
                    catch (RuntimeException | LinkageError ignored) { }
                }
            }));
        });
    }

    public static void applyOwned(ClientRoomSession.Token owner, Connection source, Runnable apply) {
        if (ClientRoomSession.owns(owner, source)) {
            apply.run();
        } else {
            count(net.methanium.veiled.debug.performance.PerformanceCounter.CLIENT_PACKETS_STALE_CONNECTION);
        }
    }

    public static void count(net.methanium.veiled.debug.performance.PerformanceCounter counter) {
        try { net.methanium.veiled.debug.performance.PerformanceRegistry.shared.add(counter, 1); }
        catch (RuntimeException | LinkageError ignored) { }
    }

}
