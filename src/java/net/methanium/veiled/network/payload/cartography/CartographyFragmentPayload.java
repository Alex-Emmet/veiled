package net.methanium.veiled.network.payload.cartography;

import net.methanium.veiled.map.cartography.validation.*;

import java.util.UUID;
import net.methanium.veiled.map.cartography.validation.CartographyLimits;
import net.minecraft.network.RegistryFriendlyByteBuf;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;

public record CartographyFragmentPayload(UUID matchId, String hash, int index, byte[] bytes) implements CustomPacketPayload {
    public CartographyFragmentPayload {
        if (index < 0 || index >= CartographyLimits.FRAGMENTS || bytes.length < 1 || bytes.length > CartographyLimits.FRAGMENT_BYTES)
            throw new IllegalArgumentException("Invalid cartography fragment");
        bytes = bytes.clone();
    }
    @Override public byte[] bytes() { return bytes.clone(); }
    public static final Type<CartographyFragmentPayload> TYPE = new Type<>(net.methanium.veiled.Veiled.id("cartography_fragment"));
    public static final StreamCodec<RegistryFriendlyByteBuf, CartographyFragmentPayload> CODEC = StreamCodec.of(
        (buf, value) -> { buf.writeUUID(value.matchId()); buf.writeUtf(value.hash(), 64); buf.writeVarInt(value.index()); buf.writeByteArray(value.bytes()); },
        buf -> new CartographyFragmentPayload(buf.readUUID(), buf.readUtf(64), buf.readVarInt(), buf.readByteArray(CartographyLimits.FRAGMENT_BYTES)));
    @Override public Type<? extends CustomPacketPayload> type() { return TYPE; }
}
