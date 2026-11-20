package net.methanium.veiled.network.payload.match;

import net.methanium.veiled.network.payload.gameplay.action.GameplayRequestHeader;
import java.util.UUID;

import net.minecraft.network.RegistryFriendlyByteBuf;
import net.minecraft.network.codec.ByteBufCodecs;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;
import net.methanium.veiled.Veiled;

public record CallEarlyEndPayload(GameplayRequestHeader header, UUID matchId) implements CustomPacketPayload {
    public static final Type<CallEarlyEndPayload> TYPE = new Type<>(Veiled.id("call_early_end"));
    public static final StreamCodec<RegistryFriendlyByteBuf, CallEarlyEndPayload> CODEC = StreamCodec.composite(
            GameplayRequestHeader.CODEC, CallEarlyEndPayload::header,
            ByteBufCodecs.STRING_UTF8.map(UUID::fromString, UUID::toString),
        CallEarlyEndPayload::matchId, CallEarlyEndPayload::new);

    @Override public Type<? extends CustomPacketPayload> type() { return TYPE; }
}
