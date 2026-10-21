package net.methanium.veiled.network.payload;

import java.util.HashSet;
import java.util.Set;
import net.minecraft.core.BlockPos;
import net.minecraft.network.RegistryFriendlyByteBuf;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;
import net.minecraft.resources.Identifier;

public record KnockTargetsPayload(Identifier dimension, Set<BlockPos> targets) implements CustomPacketPayload {
    public KnockTargetsPayload { targets = Set.copyOf(targets); }
    public static final Type<KnockTargetsPayload> TYPE = new Type<>(net.methanium.veiled.Veiled.id("knock_targets"));
    public static final StreamCodec<RegistryFriendlyByteBuf, KnockTargetsPayload> CODEC = StreamCodec.of(
        (buf, value) -> {
            buf.writeIdentifier(value.dimension());
            buf.writeVarInt(value.targets().size());
            for (var pos : value.targets()) buf.writeBlockPos(pos);
        }, buf -> {
            var dimension = buf.readIdentifier();
            int count = buf.readVarInt();
            if (count < 0 || count > 65536) throw new IllegalArgumentException("Invalid knock target count");
            var positions = new HashSet<BlockPos>();
            for (int i = 0; i < count; i++) positions.add(buf.readBlockPos());
            return new KnockTargetsPayload(dimension, positions);
        });
    @Override public Type<? extends CustomPacketPayload> type() { return TYPE; }
}
