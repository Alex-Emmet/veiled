package net.methanium.veiled.network.payload.observer;

import java.util.Objects;
import java.util.UUID;
import net.methanium.veiled.Veiled;
import net.minecraft.network.RegistryFriendlyByteBuf;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;

public record RequestObserverResynchronizationPayload(UUID roomEpoch, UUID matchId, UUID observerSessionId)
        implements CustomPacketPayload {
    public RequestObserverResynchronizationPayload {
        Objects.requireNonNull(roomEpoch);
        Objects.requireNonNull(matchId);
        Objects.requireNonNull(observerSessionId);
    }
    public static final Type<RequestObserverResynchronizationPayload> TYPE = new Type<>(Veiled.id("observer_resynchronize"));
    public static final StreamCodec<RegistryFriendlyByteBuf, RequestObserverResynchronizationPayload> CODEC = StreamCodec.of(
        (buffer, value) -> { buffer.writeUUID(value.roomEpoch()); buffer.writeUUID(value.matchId()); buffer.writeUUID(value.observerSessionId()); },
        buffer -> new RequestObserverResynchronizationPayload(buffer.readUUID(), buffer.readUUID(), buffer.readUUID()));
    @Override public Type<RequestObserverResynchronizationPayload> type() { return TYPE; }
}
