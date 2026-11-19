package net.methanium.veiled.network.payload.observer;

import java.util.UUID;
import net.methanium.veiled.Veiled;
import net.minecraft.network.RegistryFriendlyByteBuf;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;

public record ObserverReferencePayload(
        UUID roomEpoch, UUID matchId, UUID observerSessionId,
        UUID requestId, UUID itemId, long itemRevision, boolean open)
        implements CustomPacketPayload {
    public ObserverReferencePayload {
        java.util.Objects.requireNonNull(roomEpoch);
        java.util.Objects.requireNonNull(matchId);
        java.util.Objects.requireNonNull(observerSessionId);
        java.util.Objects.requireNonNull(requestId);
        java.util.Objects.requireNonNull(itemId);
        if (itemRevision < 0) throw new IllegalArgumentException("Negative item revision");
    }
    public static final Type<ObserverReferencePayload> TYPE =
        new Type<>(Veiled.id("observer_reference"));
    public static final StreamCodec<RegistryFriendlyByteBuf, ObserverReferencePayload> CODEC =
        StreamCodec.of((buffer, value) -> {
            buffer.writeUUID(value.roomEpoch());
            buffer.writeUUID(value.matchId());
            buffer.writeUUID(value.observerSessionId());
            buffer.writeUUID(value.requestId());
            buffer.writeUUID(value.itemId());
            buffer.writeVarLong(value.itemRevision());
            buffer.writeBoolean(value.open());
        }, buffer -> new ObserverReferencePayload(
            buffer.readUUID(), buffer.readUUID(), buffer.readUUID(),
            buffer.readUUID(), buffer.readUUID(), buffer.readVarLong(),
            buffer.readBoolean()));
    @Override public Type<ObserverReferencePayload> type() { return TYPE; }
}
