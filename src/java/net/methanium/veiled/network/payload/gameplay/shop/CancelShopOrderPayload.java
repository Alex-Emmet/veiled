package net.methanium.veiled.network.payload.gameplay.shop;

import java.util.UUID;
import net.methanium.veiled.Veiled;
import net.minecraft.network.RegistryFriendlyByteBuf;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;

public record CancelShopOrderPayload(UUID matchId, UUID requestId, UUID orderId) implements CustomPacketPayload {
    public static final Type<CancelShopOrderPayload> TYPE = new Type<>(Veiled.id("cancel_shop_order"));
    public static final StreamCodec<RegistryFriendlyByteBuf, CancelShopOrderPayload> CODEC = StreamCodec.of(
        (buf, value) -> { buf.writeUUID(value.matchId()); buf.writeUUID(value.requestId()); buf.writeUUID(value.orderId()); },
        buf -> new CancelShopOrderPayload(buf.readUUID(), buf.readUUID(), buf.readUUID()));
    @Override public Type<? extends CustomPacketPayload> type() { return TYPE; }
}
