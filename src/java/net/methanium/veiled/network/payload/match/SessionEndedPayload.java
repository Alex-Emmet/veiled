package net.methanium.veiled.network.payload.match;

import net.methanium.veiled.Veiled;
import net.minecraft.network.RegistryFriendlyByteBuf;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;
import java.util.UUID;
import net.minecraft.network.codec.ByteBufCodecs;

public record SessionEndedPayload(UUID matchId) implements CustomPacketPayload {
    public static final Type<SessionEndedPayload> TYPE = new Type<>(Veiled.id("session_ended"));
    public static final StreamCodec<RegistryFriendlyByteBuf, SessionEndedPayload> CODEC =
        StreamCodec.composite(ByteBufCodecs.STRING_UTF8.map(UUID::fromString, UUID::toString),
            SessionEndedPayload::matchId, SessionEndedPayload::new);

    @Override
    public Type<? extends CustomPacketPayload> type() {
        return TYPE;
    }
}
