package net.methanium.veiled.network.payload.cartography;

import java.util.UUID;
import net.minecraft.network.RegistryFriendlyByteBuf;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;

public record CartographyUnavailablePayload(UUID matchId) implements CustomPacketPayload {
    public static final Type<CartographyUnavailablePayload> TYPE = new Type<>(net.methanium.veiled.Veiled.id("cartography_unavailable"));
    public static final StreamCodec<RegistryFriendlyByteBuf, CartographyUnavailablePayload> CODEC = StreamCodec.of(
        (buf, value) -> buf.writeUUID(value.matchId()), buf -> new CartographyUnavailablePayload(buf.readUUID()));
    @Override public Type<? extends CustomPacketPayload> type() { return TYPE; }
}
