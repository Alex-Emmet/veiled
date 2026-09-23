package net.methanium.veiled.network.payload;

import net.methanium.veiled.Veiled;
import net.methanium.veiled.network.PlayerGameViewCodec;
import net.methanium.veiled.network.view.PlayerGameView;
import net.minecraft.network.RegistryFriendlyByteBuf;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;

public record GameViewPayload(
    PlayerGameView view
) implements CustomPacketPayload {

    public static final Type<GameViewPayload>
        TYPE =
            new Type<>(
                Veiled.id("game_view")
            );

    public static final StreamCodec<
        RegistryFriendlyByteBuf,
        GameViewPayload
    > CODEC =
        StreamCodec.composite(
            PlayerGameViewCodec.CODEC,
            GameViewPayload::view,
            GameViewPayload::new
        );

    @Override
    public Type<? extends
            CustomPacketPayload>
    type() {
        return TYPE;
    }
}
