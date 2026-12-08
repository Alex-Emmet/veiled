package net.methanium.veiled.network.payload.setup.snapshot;

import net.methanium.veiled.Veiled;
import net.minecraft.network.RegistryFriendlyByteBuf;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;

public record ApplyMatchPresetPayload(String presetId) implements CustomPacketPayload {
    public static final Type<ApplyMatchPresetPayload> TYPE = new Type<>(Veiled.id("apply_match_preset"));
    public static final StreamCodec<RegistryFriendlyByteBuf, ApplyMatchPresetPayload> CODEC = StreamCodec.of(
        (buf, payload) -> buf.writeUtf(payload.presetId()), buf -> new ApplyMatchPresetPayload(buf.readUtf()));
    @Override public Type<? extends CustomPacketPayload> type() { return TYPE; }
}
