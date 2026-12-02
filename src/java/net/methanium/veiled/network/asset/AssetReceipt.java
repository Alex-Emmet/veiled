package net.methanium.veiled.network.asset;

import java.util.UUID;
import net.fabricmc.fabric.api.networking.v1.PayloadTypeRegistry;
import net.fabricmc.fabric.api.networking.v1.ServerPlayNetworking;
import net.methanium.veiled.Veiled;
import net.methanium.veiled.server.ServerRuntime;
import net.minecraft.core.UUIDUtil;
import net.minecraft.network.RegistryFriendlyByteBuf;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;

public final class AssetReceipt {
    private AssetReceipt() {}

    public record Marker(UUID id) implements CustomPacketPayload {
        public static final Type<Marker> TYPE = new Type<>(Veiled.id("asset_receipt_marker"));
        public static final StreamCodec<RegistryFriendlyByteBuf, Marker> CODEC =
            StreamCodec.composite(UUIDUtil.STREAM_CODEC, Marker::id, Marker::new);

        @Override public Type<Marker> type() { return TYPE; }
    }

    public record Ack(UUID id) implements CustomPacketPayload {
        public static final Type<Ack> TYPE = new Type<>(Veiled.id("asset_receipt_ack"));
        public static final StreamCodec<RegistryFriendlyByteBuf, Ack> CODEC =
            StreamCodec.composite(UUIDUtil.STREAM_CODEC, Ack::id, Ack::new);

        @Override public Type<Ack> type() { return TYPE; }
    }

    public static void registerTypes() {
        PayloadTypeRegistry.clientboundPlay().register(Marker.TYPE, Marker.CODEC);
        PayloadTypeRegistry.serverboundPlay().register(Ack.TYPE, Ack.CODEC);
    }

    public static void registerServer() {
        ServerPlayNetworking.registerGlobalReceiver(Ack.TYPE, (ack, context) ->
            ServerRuntime.get(context.server()).assetSendScheduler().acknowledge(context.player(), ack.id()));
    }
}
