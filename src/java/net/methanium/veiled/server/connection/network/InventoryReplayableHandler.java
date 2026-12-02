package net.methanium.veiled.server.connection.network;

import java.util.UUID;
import java.util.function.BiFunction;
import java.util.function.BiPredicate;
import java.util.function.Function;
import net.fabricmc.fabric.api.networking.v1.ServerPlayNetworking;
import net.methanium.veiled.network.payload.inventory.InventoryOperationResultPayload;
import net.minecraft.network.RegistryFriendlyByteBuf;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;
import net.minecraft.server.level.ServerPlayer;

/**
 * Feature side of a replayable inventory route. The transport owns receipts and budget order; the feature
 * captures bounded first-arrival data, revalidates and executes fresh work, and republishes recorded results.
 */
public record InventoryReplayableHandler<P extends CustomPacketPayload>(
        Function<P, UUID> nonce,
        StreamCodec<RegistryFriendlyByteBuf, P> codec,
        BiPredicate<ServerPlayer, P> captureFirstArrival,
        BiFunction<ServerPlayer, P, InventoryOperationResultPayload.Outcome> executeFresh,
        Publisher<P> publish) {
    public interface Publisher<P> {
        void publish(ServerPlayer player, P payload, InventoryOperationResultPayload result, boolean replay);
    }

    public static <P> void sendResult(ServerPlayer player, P payload, InventoryOperationResultPayload result, boolean replay) {
        ServerPlayNetworking.send(player, result);
    }
}
