package net.methanium.veiled.network.payload.cartography;

import net.methanium.veiled.map.cartography.validation.*;

import java.util.UUID;
import net.methanium.veiled.map.cartography.validation.CartographyLimits;
import net.minecraft.network.RegistryFriendlyByteBuf;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;

public record CartographyEditorFragmentPayload(UUID sessionId, long revision, String hash, int index,
        byte[] bytes) implements CustomPacketPayload {
    public CartographyEditorFragmentPayload {
        if (index < 0 || index >= CartographyLimits.FRAGMENTS || bytes.length < 1 || bytes.length > CartographyLimits.FRAGMENT_BYTES)
            throw new IllegalArgumentException("Invalid editor cartography fragment");
        bytes = bytes.clone();
    }
    @Override public byte[] bytes() { return bytes.clone(); }
    public static final Type<CartographyEditorFragmentPayload> TYPE = new Type<>(net.methanium.veiled.Veiled.id("cartography_editor_fragment"));
    public static final StreamCodec<RegistryFriendlyByteBuf, CartographyEditorFragmentPayload> CODEC = StreamCodec.of(
        (buf, value) -> { buf.writeUUID(value.sessionId()); buf.writeLong(value.revision()); buf.writeUtf(value.hash(), 64); buf.writeVarInt(value.index()); buf.writeByteArray(value.bytes()); },
        buf -> new CartographyEditorFragmentPayload(buf.readUUID(), buf.readLong(), buf.readUtf(64), buf.readVarInt(), buf.readByteArray(CartographyLimits.FRAGMENT_BYTES)));
    @Override public Type<? extends CustomPacketPayload> type() { return TYPE; }
}
