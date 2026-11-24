package net.methanium.veiled.network.payload.spatial;

import net.methanium.veiled.Veiled;
import net.minecraft.network.FriendlyByteBuf;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;

public record BoundaryProtocolV2Payload() implements CustomPacketPayload {
    public static final Type<BoundaryProtocolV2Payload> TYPE = new Type<>(Veiled.id("spatial_boundary_protocol_v2"));
    public static final StreamCodec<FriendlyByteBuf, BoundaryProtocolV2Payload> CODEC = StreamCodec.unit(new BoundaryProtocolV2Payload());

    @Override
    public Type<? extends CustomPacketPayload> type() { return TYPE; }
}
