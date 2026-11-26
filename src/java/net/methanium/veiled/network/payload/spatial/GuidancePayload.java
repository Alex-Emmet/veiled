package net.methanium.veiled.network.payload.spatial;

import net.methanium.veiled.spatial.GuidanceUpdate;
import net.methanium.veiled.network.codec.common.SpatialCodecs;
import net.minecraft.network.RegistryFriendlyByteBuf;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;

public record GuidancePayload(GuidanceUpdate update) implements CustomPacketPayload {
    public static final Type<GuidancePayload> TYPE = new Type<>(net.methanium.veiled.Veiled.id("spatial_guidance_v3"));
    public static final StreamCodec<RegistryFriendlyByteBuf, GuidancePayload> CODEC = StreamCodec.of(
        (buf, value) -> SpatialCodecs.guidance(buf, value.update()), buf -> new GuidancePayload(SpatialCodecs.guidance(buf)));
    @Override public Type<? extends CustomPacketPayload> type() { return TYPE; }
}
