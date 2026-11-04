package net.methanium.veiled.network.payload.setup;

import net.methanium.veiled.Veiled;
import net.methanium.veiled.network.GameSettingsViewCodec;
import net.methanium.veiled.network.view.GameSettingsView;
import net.minecraft.network.RegistryFriendlyByteBuf;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;

public record GameSettingsPayload(GameSettingsView view, boolean open) implements CustomPacketPayload {
    public static final Type<GameSettingsPayload> TYPE = new Type<>(Veiled.id("game_settings"));
    public static final StreamCodec<RegistryFriendlyByteBuf, GameSettingsPayload> CODEC = StreamCodec.composite(
        GameSettingsViewCodec.CODEC, GameSettingsPayload::view, net.minecraft.network.codec.ByteBufCodecs.BOOL,
        GameSettingsPayload::open, GameSettingsPayload::new);
    public Type<? extends CustomPacketPayload> type() { return TYPE; }
}
