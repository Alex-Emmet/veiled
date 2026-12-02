package net.methanium.veiled.network.payload.setup.room;

import net.methanium.veiled.Veiled;
import net.methanium.veiled.connection.JoinState;
import net.minecraft.network.RegistryFriendlyByteBuf;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;

import java.util.Objects;
import java.util.UUID;

public record SetLobbyParticipantStatePayload(UUID roomEpoch, UUID operationId, long expectedPreferenceRevision,
        UUID playerId, JoinState state) implements CustomPacketPayload {
    public SetLobbyParticipantStatePayload {
        Objects.requireNonNull(roomEpoch);
        Objects.requireNonNull(operationId);
        Objects.requireNonNull(playerId);
        Objects.requireNonNull(state);
        if (expectedPreferenceRevision < 0) throw new IllegalArgumentException("Negative roster preference revision");
    }

    public static final Type<SetLobbyParticipantStatePayload> TYPE = new Type<>(Veiled.id("set_lobby_participant_state"));
    public static final StreamCodec<RegistryFriendlyByteBuf, SetLobbyParticipantStatePayload> CODEC = StreamCodec.of(
        (buf, value) -> {
            writeOperation(buf, value.roomEpoch(), value.operationId(), value.expectedPreferenceRevision());
            buf.writeUUID(value.playerId());
            buf.writeEnum(value.state());
        },
        buf -> new SetLobbyParticipantStatePayload(buf.readUUID(), buf.readUUID(), buf.readVarLong(), buf.readUUID(),
            buf.readEnum(JoinState.class)));

    @Override public Type<? extends CustomPacketPayload> type() { return TYPE; }

    private static void writeOperation(RegistryFriendlyByteBuf buffer, UUID roomEpoch, UUID operationId, long revision) {
        buffer.writeUUID(roomEpoch);
        buffer.writeUUID(operationId);
        buffer.writeVarLong(revision);
    }

    public record Result(UUID roomEpoch, UUID operationId, long preferenceRevision, Status status) implements CustomPacketPayload {
        public enum Status { PENDING, COMMITTED, CONFLICT, FORBIDDEN, BUSY, STORAGE_FAILED, STORAGE_UNCERTAIN }

        public static final Type<Result> TYPE = new Type<>(Veiled.id("lobby_participant_state_result"));
        public static final StreamCodec<RegistryFriendlyByteBuf, Result> CODEC = StreamCodec.of(
            (buf, value) -> {
                writeOperation(buf, value.roomEpoch(), value.operationId(), value.preferenceRevision());
                buf.writeEnum(value.status());
            },
            buf -> new Result(buf.readUUID(), buf.readUUID(), buf.readVarLong(), buf.readEnum(Status.class)));

        @Override public Type<? extends CustomPacketPayload> type() { return TYPE; }
    }
}
