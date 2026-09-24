package net.methanium.veiled.network.payload;

import net.methanium.veiled.Veiled;
import net.minecraft.network.RegistryFriendlyByteBuf;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;
import java.util.UUID;
import net.minecraft.network.codec.ByteBufCodecs;

public record ToggleHandPayload(UUID matchId)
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
        StreamCodec.composite(ByteBufCodecs.STRING_UTF8.map(UUID::fromString, UUID::toString),
            ToggleHandPayload::matchId, ToggleHandPayload::new);

    @Override
    public Type<? extends
            CustomPacketPayload>
    type() {
        return TYPE;
    }
}
