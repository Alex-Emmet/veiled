package net.methanium.veiled.network.payload.inventory;

import java.util.UUID;
import net.methanium.veiled.Veiled;
import net.minecraft.core.UUIDUtil;
import net.minecraft.network.RegistryFriendlyByteBuf;
import net.minecraft.network.codec.ByteBufCodecs;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;

public record TuneWavewatcherPayload(UUID item, long revision, int steps) implements CustomPacketPayload {
    public static final int MAX_STEPS = 32;
    public static final Type<TuneWavewatcherPayload> TYPE = new Type<>(Veiled.id("tune_wavewatcher"));
    public static final StreamCodec<RegistryFriendlyByteBuf, TuneWavewatcherPayload> CODEC = StreamCodec.composite(
        UUIDUtil.STREAM_CODEC, TuneWavewatcherPayload::item,
        ByteBufCodecs.VAR_LONG, TuneWavewatcherPayload::revision,
        ByteBufCodecs.VAR_INT, TuneWavewatcherPayload::steps,
        TuneWavewatcherPayload::new);

    @Override public Type<? extends CustomPacketPayload> type() { return TYPE; }
}
