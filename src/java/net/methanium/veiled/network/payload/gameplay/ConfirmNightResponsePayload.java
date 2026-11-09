package net.methanium.veiled.network.payload.gameplay;

import java.util.UUID;
import net.methanium.veiled.Veiled;
import net.minecraft.network.RegistryFriendlyByteBuf;
import net.minecraft.network.codec.ByteBufCodecs;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;

public record ConfirmNightResponsePayload(UUID matchId, int round, long seenRevision) implements CustomPacketPayload {
    public static final Type<ConfirmNightResponsePayload> TYPE = new Type<>(Veiled.id("confirm_night_response"));
    public static final StreamCodec<RegistryFriendlyByteBuf, ConfirmNightResponsePayload> CODEC = StreamCodec.composite(
        ByteBufCodecs.STRING_UTF8.map(UUID::fromString, UUID::toString), ConfirmNightResponsePayload::matchId,
        ByteBufCodecs.VAR_INT, ConfirmNightResponsePayload::round,
        ByteBufCodecs.VAR_LONG, ConfirmNightResponsePayload::seenRevision, ConfirmNightResponsePayload::new);
    @Override public Type<? extends CustomPacketPayload> type() { return TYPE; }
}
