package net.methanium.veiled.network.payload.setup.settings;

import net.methanium.veiled.Veiled;
import net.minecraft.network.RegistryFriendlyByteBuf;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;

public record ClearAllGameSettingOverridesPayload() implements CustomPacketPayload {
    public static final Type<ClearAllGameSettingOverridesPayload> TYPE = new Type<>(Veiled.id("clear_all_game_settings"));
    public static final StreamCodec<RegistryFriendlyByteBuf, ClearAllGameSettingOverridesPayload> CODEC =
        StreamCodec.unit(new ClearAllGameSettingOverridesPayload());
    public Type<? extends CustomPacketPayload> type() { return TYPE; }
}
