package net.methanium.veiled.item;

import io.netty.buffer.ByteBuf;
import java.util.UUID;
import net.minecraft.core.UUIDUtil;
import net.minecraft.network.codec.ByteBufCodecs;
import net.minecraft.network.codec.StreamCodec;

public record LanternObservation(UUID handle, long revision) {
    public LanternObservation {
        if (revision < 0) throw new IllegalArgumentException("Invalid lantern observation revision");
    }

    public static final StreamCodec<ByteBuf, LanternObservation> CODEC = StreamCodec.composite(
        UUIDUtil.STREAM_CODEC, LanternObservation::handle,
        ByteBufCodecs.VAR_LONG, LanternObservation::revision,
        LanternObservation::new);
}
