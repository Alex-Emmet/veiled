package net.methanium.veiled.network.payload.setup;

import java.util.UUID;
import net.methanium.veiled.Veiled;
import net.methanium.veiled.server.JoinState;
import net.minecraft.network.RegistryFriendlyByteBuf;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;

public record SetLobbyParticipantStatePayload(UUID playerId, JoinState state) implements CustomPacketPayload {
    public static final Type<SetLobbyParticipantStatePayload> TYPE = new Type<>(Veiled.id("set_lobby_participant_state"));
    public static final StreamCodec<RegistryFriendlyByteBuf, SetLobbyParticipantStatePayload> CODEC = StreamCodec.of(
        (buf, value) -> { buf.writeUUID(value.playerId()); buf.writeEnum(value.state()); },
        buf -> new SetLobbyParticipantStatePayload(buf.readUUID(), buf.readEnum(JoinState.class)));
    @Override public Type<? extends CustomPacketPayload> type() { return TYPE; }
}
