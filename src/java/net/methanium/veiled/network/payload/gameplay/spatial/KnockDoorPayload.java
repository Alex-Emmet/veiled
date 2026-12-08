package net.methanium.veiled.network.payload.gameplay.spatial;

import net.minecraft.core.BlockPos;
import net.minecraft.network.RegistryFriendlyByteBuf;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;

public record KnockDoorPayload(BlockPos position) implements CustomPacketPayload {
    public KnockDoorPayload { position = position.immutable(); }
    public static final Type<KnockDoorPayload> TYPE = new Type<>(net.methanium.veiled.Veiled.id("knock_door"));
    public static final StreamCodec<RegistryFriendlyByteBuf, KnockDoorPayload> CODEC = StreamCodec.of(
        (buf, value) -> buf.writeBlockPos(value.position()), buf -> new KnockDoorPayload(buf.readBlockPos()));
    @Override public Type<? extends CustomPacketPayload> type() { return TYPE; }
}
