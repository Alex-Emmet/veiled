package net.methanium.veiled.network.payload.setup.room;

import java.util.Objects;
import java.util.UUID;
import net.methanium.veiled.Veiled;
import net.methanium.veiled.network.codec.setup.LobbyStatusViewCodec;
import net.minecraft.core.UUIDUtil;
import net.minecraft.network.RegistryFriendlyByteBuf;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;

public record LobbyActionResultPayload(UUID operationId, UUID roomEpoch, Status status) implements CustomPacketPayload {
    public enum Status { ACCEPTED, STALE_CONTEXT, UNAVAILABLE, FORBIDDEN, BUSY }

    public static final Type<LobbyActionResultPayload> TYPE = new Type<>(Veiled.id("lobby_action_result_v1"));
    public static final StreamCodec<RegistryFriendlyByteBuf, LobbyActionResultPayload> CODEC = StreamCodec.of((buf, result) -> {
        buf.writeUUID(result.operationId());
        buf.writeUUID(result.roomEpoch());
        LobbyStatusViewCodec.result(buf, result.status());
    }, buf -> new LobbyActionResultPayload(buf.readUUID(), buf.readUUID(), LobbyStatusViewCodec.result(buf)));

    public LobbyActionResultPayload {
        Objects.requireNonNull(operationId);
        Objects.requireNonNull(roomEpoch);
        Objects.requireNonNull(status);
    }

    @Override public Type<LobbyActionResultPayload> type() { return TYPE; }

    public record Acknowledge(UUID operationId, UUID roomEpoch) implements CustomPacketPayload {
        public static final Type<Acknowledge> TYPE = new Type<>(Veiled.id("lobby_action_acknowledge_v1"));
        public static final StreamCodec<RegistryFriendlyByteBuf, Acknowledge> CODEC = StreamCodec.composite(
            UUIDUtil.STREAM_CODEC, Acknowledge::operationId, UUIDUtil.STREAM_CODEC, Acknowledge::roomEpoch, Acknowledge::new);

        @Override public Type<Acknowledge> type() { return TYPE; }
    }
}
