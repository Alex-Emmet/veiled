package net.methanium.veiled.network.payload.spatial;

import net.methanium.veiled.network.boundary.BoundaryCodecs;
import net.methanium.veiled.spatial.BoundaryUpdate;
import net.minecraft.network.RegistryFriendlyByteBuf;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;

public record BoundaryPayload(BoundaryUpdate update) implements CustomPacketPayload {
    public static final Type<BoundaryPayload> TYPE = new Type<>(net.methanium.veiled.Veiled.id("spatial_boundaries_v1"));
    public static final StreamCodec<RegistryFriendlyByteBuf, BoundaryPayload> CODEC = StreamCodec.of(
        (buf, payload) -> BoundaryCodecs.writeUpdate(buf, payload.update()), buf -> new BoundaryPayload(BoundaryCodecs.readUpdate(buf)));
    @Override public Type<? extends CustomPacketPayload> type() { return TYPE; }
}
