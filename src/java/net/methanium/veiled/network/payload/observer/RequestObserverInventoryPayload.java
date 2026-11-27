package net.methanium.veiled.network.payload.observer;

import java.util.Objects;
import java.util.UUID;
import net.methanium.veiled.Veiled;
import net.minecraft.network.RegistryFriendlyByteBuf;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;

public record RequestObserverInventoryPayload(UUID nonce, UUID roomEpoch, UUID matchId, UUID observerSessionId, UUID requestId)
        implements CustomPacketPayload {
    public RequestObserverInventoryPayload {
        Objects.requireNonNull(nonce);
        Objects.requireNonNull(roomEpoch);
        Objects.requireNonNull(matchId);
        Objects.requireNonNull(observerSessionId);
        Objects.requireNonNull(requestId);
    }
    public static final Type<RequestObserverInventoryPayload> TYPE = new Type<>(Veiled.id("request_observer_inventory"));
    public static final StreamCodec<RegistryFriendlyByteBuf, RequestObserverInventoryPayload> CODEC = StreamCodec.of(
        (buffer, value) -> { buffer.writeUUID(value.nonce()); buffer.writeUUID(value.roomEpoch()); buffer.writeUUID(value.matchId());
            buffer.writeUUID(value.observerSessionId()); buffer.writeUUID(value.requestId()); },
        buffer -> new RequestObserverInventoryPayload(buffer.readUUID(), buffer.readUUID(), buffer.readUUID(), buffer.readUUID(),
            buffer.readUUID()));
    @Override public Type<RequestObserverInventoryPayload> type() { return TYPE; }
}
