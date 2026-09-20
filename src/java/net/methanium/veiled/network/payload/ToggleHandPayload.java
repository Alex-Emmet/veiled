package net.methanium.veiled.network.payload;

import net.methanium.veiled.Veiled;
import net.minecraft.network.RegistryFriendlyByteBuf;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;

public record ToggleHandPayload()
        implements CustomPacketPayload {

    public static final Type<ToggleHandPayload>
        TYPE =
            new Type<>(
                Veiled.id("toggle_hand")
            );

    public static final StreamCodec<
        RegistryFriendlyByteBuf,
        ToggleHandPayload
    > CODEC =
        StreamCodec.unit(
            new ToggleHandPayload()
        );

    @Override
    public Type<? extends
            CustomPacketPayload>
    type() {
        return TYPE;
    }
}
