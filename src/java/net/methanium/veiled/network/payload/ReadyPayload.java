package net.methanium.veiled.network.payload;

import net.methanium.veiled.Veiled;
import net.minecraft.network.RegistryFriendlyByteBuf;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;

public record ReadyPayload()
        implements CustomPacketPayload {

    public static final Type<ReadyPayload>
        TYPE =
            new Type<>(
                Veiled.id("ready")
            );

    public static final StreamCodec<
        RegistryFriendlyByteBuf,
        ReadyPayload
    > CODEC =
        StreamCodec.unit(
            new ReadyPayload()
        );

    @Override
    public Type<? extends
            CustomPacketPayload>
    type() {
        return TYPE;
    }
}
