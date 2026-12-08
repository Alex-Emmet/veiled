package net.methanium.veiled.network.payload.setup.roster;

import net.methanium.veiled.Veiled;
import net.minecraft.network.RegistryFriendlyByteBuf;
import net.minecraft.network.codec.ByteBufCodecs;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;

public record ApplyRosterPresetPayload(String presetId) implements CustomPacketPayload {
    public static final Type<ApplyRosterPresetPayload> TYPE = new Type<>(Veiled.id("apply_roster_preset"));
    public static final StreamCodec<RegistryFriendlyByteBuf, ApplyRosterPresetPayload> CODEC = StreamCodec.composite(
        ByteBufCodecs.STRING_UTF8, ApplyRosterPresetPayload::presetId, ApplyRosterPresetPayload::new);
    @Override public Type<? extends CustomPacketPayload> type() { return TYPE; }
}
