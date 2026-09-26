package net.methanium.veiled.network.payload;

import java.util.UUID;

import net.methanium.veiled.Veiled;
import net.minecraft.network.RegistryFriendlyByteBuf;
import net.minecraft.network.codec.ByteBufCodecs;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;

public record SetNightReadyPayload(UUID matchId, boolean ready) implements CustomPacketPayload {
    public static final Type<SetNightReadyPayload> TYPE = new Type<>(Veiled.id("set_night_ready"));
    public static final StreamCodec<RegistryFriendlyByteBuf, SetNightReadyPayload> CODEC = StreamCodec.composite(
        ByteBufCodecs.STRING_UTF8.map(UUID::fromString, UUID::toString), SetNightReadyPayload::matchId,
        ByteBufCodecs.BOOL, SetNightReadyPayload::ready,
        SetNightReadyPayload::new
    );

    @Override
    public Type<? extends CustomPacketPayload> type() { return TYPE; }
}
