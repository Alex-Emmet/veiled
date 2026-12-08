package net.methanium.veiled.network.payload.gameplay.shop;

import java.util.UUID;
import net.methanium.veiled.Veiled;
import net.minecraft.network.RegistryFriendlyByteBuf;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;

public record PlaceShopOrderPayload(UUID matchId, UUID requestId, String productId, int expectedPrice) implements CustomPacketPayload {
    public static final Type<PlaceShopOrderPayload> TYPE = new Type<>(Veiled.id("place_shop_order"));
    public static final StreamCodec<RegistryFriendlyByteBuf, PlaceShopOrderPayload> CODEC = StreamCodec.of(
        (buf, value) -> {
            buf.writeUUID(value.matchId());
            buf.writeUUID(value.requestId());
            buf.writeUtf(value.productId(), 128);
            buf.writeVarInt(value.expectedPrice());
        }, buf -> new PlaceShopOrderPayload(buf.readUUID(), buf.readUUID(), buf.readUtf(128), buf.readVarInt()));
    @Override public Type<? extends CustomPacketPayload> type() { return TYPE; }
}
