package net.methanium.veiled.network.payload.gameplay;

import net.methanium.veiled.Veiled;
import net.methanium.veiled.game.meeting.HandState;
import net.minecraft.network.RegistryFriendlyByteBuf;
import net.minecraft.network.codec.ByteBufCodecs;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;

public record ToggleHandPayload(HandState gesture) implements CustomPacketPayload {

    public ToggleHandPayload() { this(HandState.UP); }

    public static final Type<ToggleHandPayload>
        TYPE =
            new Type<>(
                Veiled.id("toggle_hand")
            );

    public static final StreamCodec<RegistryFriendlyByteBuf, ToggleHandPayload> CODEC =
        StreamCodec.composite(
            ByteBufCodecs.STRING_UTF8.map(HandState::valueOf, HandState::name), ToggleHandPayload::gesture,
            ToggleHandPayload::new
        );

    @Override
    public Type<? extends
            CustomPacketPayload>
    type() {
        return TYPE;
    }
}
