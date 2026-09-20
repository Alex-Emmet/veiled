package net.methanium.veiled.network.payload;

import net.methanium.veiled.Veiled;
import net.minecraft.network.RegistryFriendlyByteBuf;
import net.minecraft.network.codec.ByteBufCodecs;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;

public record GameViewPayload(
    String json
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
            ByteBufCodecs.STRING_UTF8,
            GameViewPayload::json,
            GameViewPayload::new
        );

    @Override
    public Type<? extends
            CustomPacketPayload>
    type() {
        return TYPE;
    }
}
