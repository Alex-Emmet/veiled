package net.methanium.veiled.network.payload.inventory;

import java.util.UUID;

import net.methanium.veiled.Veiled;
import net.methanium.veiled.game.mechanics.meeting.HandState;
import net.minecraft.network.RegistryFriendlyByteBuf;
import net.minecraft.network.codec.ByteBufCodecs;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;

public record HandStatePayload(UUID playerId, HandState state)
        implements CustomPacketPayload {
    public static final Type<HandStatePayload> TYPE =
        new Type<>(Veiled.id("hand_state"));

    public static final StreamCodec<RegistryFriendlyByteBuf, HandStatePayload> CODEC =
        StreamCodec.composite(
            ByteBufCodecs.STRING_UTF8.map(UUID::fromString, UUID::toString), HandStatePayload::playerId,
            ByteBufCodecs.STRING_UTF8.map(HandState::valueOf, HandState::name), HandStatePayload::state,
            HandStatePayload::new
        );

    @Override
    public Type<? extends CustomPacketPayload> type() { return TYPE; }
}
