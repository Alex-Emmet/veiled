package net.methanium.veiled.network.payload.setup.room;

import java.util.Objects;
import java.util.UUID;
import net.methanium.veiled.Veiled;
import net.methanium.veiled.network.codec.setup.LobbyStatusViewCodec;
import net.methanium.veiled.network.view.setup.room.LobbyActionToken;
import net.methanium.veiled.network.view.setup.room.LobbyAdminAction;
import net.minecraft.network.RegistryFriendlyByteBuf;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;

public record LobbyActionPayload(UUID operationId, LobbyActionToken expected, LobbyAdminAction action) implements CustomPacketPayload {
    public static final Type<LobbyActionPayload> TYPE = new Type<>(Veiled.id("lobby_action_v1"));
    public static final StreamCodec<RegistryFriendlyByteBuf, LobbyActionPayload> CODEC = StreamCodec.of((buf, request) -> {
        buf.writeUUID(request.operationId());
        LobbyStatusViewCodec.writeToken(buf, request.expected());
        LobbyStatusViewCodec.action(buf, request.action());
    }, buf -> new LobbyActionPayload(buf.readUUID(), LobbyStatusViewCodec.readToken(buf), LobbyStatusViewCodec.action(buf)));

    public LobbyActionPayload {
        Objects.requireNonNull(operationId);
        Objects.requireNonNull(expected);
        Objects.requireNonNull(action);
    }

    @Override public Type<LobbyActionPayload> type() { return TYPE; }
}
