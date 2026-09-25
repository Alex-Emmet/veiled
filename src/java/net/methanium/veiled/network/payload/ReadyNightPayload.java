package net.methanium.veiled.network.payload;

import java.util.UUID;

import net.methanium.veiled.Veiled;
import net.minecraft.network.RegistryFriendlyByteBuf;
import net.minecraft.network.codec.ByteBufCodecs;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;

public record ReadyNightPayload(UUID matchId) implements CustomPacketPayload {
    public static final Type<ReadyNightPayload> TYPE = new Type<>(Veiled.id("ready_night"));
    public static final StreamCodec<RegistryFriendlyByteBuf, ReadyNightPayload> CODEC = StreamCodec.composite(
        ByteBufCodecs.STRING_UTF8.map(UUID::fromString, UUID::toString),
        ReadyNightPayload::matchId,
        ReadyNightPayload::new
    );

    @Override
    public Type<? extends CustomPacketPayload> type() { return TYPE; }
}
