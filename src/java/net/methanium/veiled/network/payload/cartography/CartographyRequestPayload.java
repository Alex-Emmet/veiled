package net.methanium.veiled.network.payload.cartography;

import java.util.UUID;
import net.minecraft.network.RegistryFriendlyByteBuf;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;

public record CartographyRequestPayload(UUID matchId, String hash) implements CustomPacketPayload {
    public static final Type<CartographyRequestPayload> TYPE = new Type<>(net.methanium.veiled.Veiled.id("cartography_request"));
    public static final StreamCodec<RegistryFriendlyByteBuf, CartographyRequestPayload> CODEC = StreamCodec.of(
        (buf, value) -> { buf.writeUUID(value.matchId()); buf.writeUtf(value.hash(), 64); },
        buf -> new CartographyRequestPayload(buf.readUUID(), buf.readUtf(64)));
    @Override public Type<? extends CustomPacketPayload> type() { return TYPE; }
}
