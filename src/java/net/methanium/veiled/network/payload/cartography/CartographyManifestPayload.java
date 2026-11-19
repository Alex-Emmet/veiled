package net.methanium.veiled.network.payload.cartography;

import net.methanium.veiled.map.cartography.validation.*;

import java.util.UUID;
import net.methanium.veiled.map.cartography.validation.CartographyLimits;
import net.minecraft.network.RegistryFriendlyByteBuf;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;

public record CartographyManifestPayload(UUID matchId, String dimension, String mapId, long revision,
        String hash, int length, int fragments) implements CustomPacketPayload {
    public static final UUID PREVIEW = new UUID(0, 0);
    public CartographyManifestPayload {
        validate(hash, length, fragments, revision);
    }
    public static void validate(String hash, int length, int fragments, long revision) {
        if (hash == null || !hash.matches("[0-9a-f]{64}") || length < 1 || length > CartographyLimits.DOCUMENT_BYTES
                || fragments != (length + CartographyLimits.FRAGMENT_BYTES - 1) / CartographyLimits.FRAGMENT_BYTES
                || fragments > CartographyLimits.FRAGMENTS || revision < 0) throw new IllegalArgumentException("Invalid cartography manifest");
    }
    public static final Type<CartographyManifestPayload> TYPE = new Type<>(net.methanium.veiled.Veiled.id("cartography_manifest"));
    public static final StreamCodec<RegistryFriendlyByteBuf, CartographyManifestPayload> CODEC = StreamCodec.of(
        (buf, value) -> { buf.writeUUID(value.matchId()); buf.writeUtf(value.dimension(), 256); buf.writeUtf(value.mapId(), 256);
            buf.writeLong(value.revision()); buf.writeUtf(value.hash(), 64); buf.writeVarInt(value.length()); buf.writeVarInt(value.fragments()); },
        buf -> new CartographyManifestPayload(buf.readUUID(), buf.readUtf(256), buf.readUtf(256), buf.readLong(), buf.readUtf(64), buf.readVarInt(), buf.readVarInt()));
    @Override public Type<? extends CustomPacketPayload> type() { return TYPE; }
}
