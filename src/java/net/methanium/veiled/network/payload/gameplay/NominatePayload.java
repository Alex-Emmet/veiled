package net.methanium.veiled.network.payload.gameplay;

import java.util.UUID;

import net.methanium.veiled.Veiled;
import net.minecraft.network.RegistryFriendlyByteBuf;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;

public record NominatePayload(UUID matchId, UUID nominee)
        implements CustomPacketPayload {

    public static final Type<NominatePayload>
        TYPE =
            new Type<>(
                Veiled.id("nominate")
            );

    public static final StreamCodec<
        RegistryFriendlyByteBuf,
        NominatePayload
    > CODEC =
        StreamCodec.composite(
            net.minecraft.network.codec.ByteBufCodecs.STRING_UTF8.map(UUID::fromString, UUID::toString),
            NominatePayload::matchId,
            net.minecraft.network.codec.ByteBufCodecs.STRING_UTF8.map(UUID::fromString, UUID::toString),
            NominatePayload::nominee,
            NominatePayload::new
        );

    @Override
    public Type<? extends
            CustomPacketPayload>
    type() {
        return TYPE;
    }
}
