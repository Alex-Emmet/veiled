package net.methanium.veiled.network.payload.spatial;

import net.minecraft.network.FriendlyByteBuf;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;

/** Configuration capability required before a connection enters play. */
public record SpatialProtocolPayload() implements CustomPacketPayload {
    public static final Type<SpatialProtocolPayload> TYPE = new Type<>(net.methanium.veiled.Veiled.id("spatial_protocol_v3"));
    public static final StreamCodec<FriendlyByteBuf, SpatialProtocolPayload> CODEC = StreamCodec.unit(new SpatialProtocolPayload());
    @Override public Type<? extends CustomPacketPayload> type() { return TYPE; }
}
