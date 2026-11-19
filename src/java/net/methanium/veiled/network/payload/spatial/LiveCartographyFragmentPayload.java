package net.methanium.veiled.network.payload.spatial;

import net.methanium.veiled.map.cartography.validation.*;

import java.util.UUID;
import net.minecraft.network.RegistryFriendlyByteBuf;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;

public record LiveCartographyFragmentPayload(UUID contextId, long sequence, String hash, int index, byte[] bytes) implements CustomPacketPayload {
    public LiveCartographyFragmentPayload {
        if (sequence < 0 || index < 0 || index >= net.methanium.veiled.map.cartography.validation.CartographyLimits.FRAGMENTS
                || bytes.length < 1 || bytes.length > 16384 || !hash.matches("[0-9a-f]{64}")) throw new IllegalArgumentException("Invalid live document fragment");
        bytes = bytes.clone();
    }
    @Override public byte[] bytes() { return bytes.clone(); }
    public static final Type<LiveCartographyFragmentPayload> TYPE = new Type<>(net.methanium.veiled.Veiled.id("spatial_cartography_fragment_v1"));
    public static final StreamCodec<RegistryFriendlyByteBuf, LiveCartographyFragmentPayload> CODEC = StreamCodec.of(
        (buf, value) -> { buf.writeUUID(value.contextId()); buf.writeVarLong(value.sequence()); buf.writeUtf(value.hash(), 64); buf.writeVarInt(value.index()); buf.writeByteArray(value.bytes); },
        buf -> new LiveCartographyFragmentPayload(buf.readUUID(), buf.readVarLong(), buf.readUtf(64), buf.readVarInt(), buf.readByteArray(16384)));
    @Override public Type<? extends CustomPacketPayload> type() { return TYPE; }
}
