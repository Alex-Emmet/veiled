package net.methanium.veiled.network.payload.setup.settings;

import net.methanium.veiled.Veiled;
import net.minecraft.network.RegistryFriendlyByteBuf;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;

public record ClearGameSettingOverridePayload(String setting) implements CustomPacketPayload {
    public static final Type<ClearGameSettingOverridePayload> TYPE = new Type<>(Veiled.id("clear_game_setting"));
    public static final StreamCodec<RegistryFriendlyByteBuf, ClearGameSettingOverridePayload> CODEC = StreamCodec.composite(
        net.minecraft.network.codec.ByteBufCodecs.STRING_UTF8, ClearGameSettingOverridePayload::setting,
        ClearGameSettingOverridePayload::new);
    public Type<? extends CustomPacketPayload> type() { return TYPE; }
}
