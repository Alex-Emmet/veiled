package net.methanium.veiled.network.payload.gameplay;

import java.util.UUID;
import net.methanium.veiled.Veiled;
import net.minecraft.network.RegistryFriendlyByteBuf;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;

public record ShopOrderReceiptPayload(UUID requestId, UUID orderId, int chargedCoins,
        int deliveryDay, int balance) implements CustomPacketPayload {
    public static final Type<ShopOrderReceiptPayload> TYPE = new Type<>(Veiled.id("shop_order_receipt"));
    public static final StreamCodec<RegistryFriendlyByteBuf, ShopOrderReceiptPayload> CODEC = StreamCodec.of(
        (buf, value) -> {
            buf.writeUUID(value.requestId());
            buf.writeUUID(value.orderId());
            buf.writeVarInt(value.chargedCoins());
            buf.writeVarInt(value.deliveryDay());
            buf.writeVarInt(value.balance());
        }, buf -> new ShopOrderReceiptPayload(buf.readUUID(), buf.readUUID(), buf.readVarInt(),
            buf.readVarInt(), buf.readVarInt()));
    @Override public Type<? extends CustomPacketPayload> type() { return TYPE; }
}
