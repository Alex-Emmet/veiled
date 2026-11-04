package net.methanium.veiled.network.payload.match;

import net.methanium.veiled.Veiled;
import net.minecraft.network.RegistryFriendlyByteBuf;
import net.minecraft.network.codec.ByteBufCodecs;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;

public record LobbyPresencePayload(int waitingPlayers) implements CustomPacketPayload {
    public static final Type<LobbyPresencePayload> TYPE = new Type<>(Veiled.id("lobby_presence"));
    public static final StreamCodec<RegistryFriendlyByteBuf, LobbyPresencePayload> CODEC = StreamCodec.composite(
        ByteBufCodecs.VAR_INT, LobbyPresencePayload::waitingPlayers, LobbyPresencePayload::new);

    @Override
    public Type<? extends CustomPacketPayload> type() { return TYPE; }
}
