package net.methanium.veiled.network.payload;

import net.methanium.veiled.Veiled;
import net.minecraft.network.RegistryFriendlyByteBuf;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;

public record OpenGameScreenPayload()
        implements CustomPacketPayload {

    public static final Type<OpenGameScreenPayload>
        TYPE =
            new Type<>(
                Veiled.id("open_game_screen")
            );

    public static final StreamCodec<
        RegistryFriendlyByteBuf,
        OpenGameScreenPayload
    > CODEC =
        StreamCodec.unit(
            new OpenGameScreenPayload()
        );

    @Override
    public Type<? extends
            CustomPacketPayload>
    type() {
        return TYPE;
    }
}
