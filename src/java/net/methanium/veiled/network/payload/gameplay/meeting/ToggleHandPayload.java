package net.methanium.veiled.network.payload.gameplay.meeting;

import net.methanium.veiled.Veiled;
import net.methanium.veiled.game.mechanics.meeting.HandState;
import net.methanium.veiled.network.payload.gameplay.action.GameplayRequestHeader;
import net.minecraft.network.RegistryFriendlyByteBuf;
import net.minecraft.network.codec.ByteBufCodecs;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;

public record ToggleHandPayload(GameplayRequestHeader header, HandState gesture) implements CustomPacketPayload {


    public static final Type<ToggleHandPayload>
        TYPE =
            new Type<>(
                Veiled.id("toggle_hand")
            );

    public static final StreamCodec<RegistryFriendlyByteBuf, ToggleHandPayload> CODEC =
        StreamCodec.composite(
            GameplayRequestHeader.CODEC, ToggleHandPayload::header,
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
