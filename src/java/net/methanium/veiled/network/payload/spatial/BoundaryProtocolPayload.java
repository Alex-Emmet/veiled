package net.methanium.veiled.network.payload.spatial;

import net.minecraft.network.FriendlyByteBuf;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;

// Configuration capability for the fixed boundary geometry and collision contract.
public record BoundaryProtocolPayload() implements CustomPacketPayload {
    public static final Type<BoundaryProtocolPayload> TYPE = new Type<>(net.methanium.veiled.Veiled.id("spatial_boundary_protocol_v1"));
    public static final StreamCodec<FriendlyByteBuf, BoundaryProtocolPayload> CODEC = StreamCodec.unit(new BoundaryProtocolPayload());
    @Override public Type<? extends CustomPacketPayload> type() { return TYPE; }
}
