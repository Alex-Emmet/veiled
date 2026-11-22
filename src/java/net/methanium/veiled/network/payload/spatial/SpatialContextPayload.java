package net.methanium.veiled.network.payload.spatial;

import net.methanium.veiled.spatial.SpatialContextUpdate;
import net.methanium.veiled.network.codec.common.SpatialCodecs;
import net.minecraft.network.RegistryFriendlyByteBuf;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;

public record SpatialContextPayload(SpatialContextUpdate update) implements CustomPacketPayload {
    public static final Type<SpatialContextPayload> TYPE = new Type<>(net.methanium.veiled.Veiled.id("spatial_context_v2"));
    public static final StreamCodec<RegistryFriendlyByteBuf, SpatialContextPayload> CODEC = StreamCodec.of(
        (buf, value) -> SpatialCodecs.context(buf, value.update()), buf -> new SpatialContextPayload(SpatialCodecs.context(buf)));
    @Override public Type<? extends CustomPacketPayload> type() { return TYPE; }
}
