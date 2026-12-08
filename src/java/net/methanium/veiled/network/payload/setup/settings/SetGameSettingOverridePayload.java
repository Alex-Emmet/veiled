package net.methanium.veiled.network.payload.setup.settings;

import net.methanium.veiled.Veiled;
import net.minecraft.network.RegistryFriendlyByteBuf;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;

public record SetGameSettingOverridePayload(String setting, String value) implements CustomPacketPayload {
    public static final Type<SetGameSettingOverridePayload> TYPE = new Type<>(Veiled.id("set_game_setting"));
    public static final StreamCodec<RegistryFriendlyByteBuf, SetGameSettingOverridePayload> CODEC = StreamCodec.composite(
        net.minecraft.network.codec.ByteBufCodecs.STRING_UTF8, SetGameSettingOverridePayload::setting,
        net.minecraft.network.codec.ByteBufCodecs.STRING_UTF8, SetGameSettingOverridePayload::value,
        SetGameSettingOverridePayload::new);
    public Type<? extends CustomPacketPayload> type() { return TYPE; }
}
