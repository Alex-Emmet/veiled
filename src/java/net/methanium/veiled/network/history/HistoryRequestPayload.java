package net.methanium.veiled.network.history;

import java.util.UUID;
import net.methanium.veiled.Veiled;
import net.minecraft.network.RegistryFriendlyByteBuf;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;

public record HistoryRequestPayload(UUID matchId, HistoryHead head, long requestId, UUID cursor, UUID continuation)
        implements CustomPacketPayload {
    public static final Type<HistoryRequestPayload> TYPE = new Type<>(Veiled.id("history_page_request"));
    public static final StreamCodec<RegistryFriendlyByteBuf, HistoryRequestPayload> CODEC =
        StreamCodec.of((buffer, payload) -> {
            buffer.writeUUID(payload.matchId());
            payload.head().write(buffer);
            buffer.writeVarLong(payload.requestId());
            buffer.writeBoolean(payload.cursor() != null);
            if (payload.cursor() != null) buffer.writeUUID(payload.cursor());
            buffer.writeBoolean(payload.continuation() != null);
            if (payload.continuation() != null) buffer.writeUUID(payload.continuation());
        }, buffer -> new HistoryRequestPayload(buffer.readUUID(), HistoryHead.read(buffer),
            buffer.readVarLong(), buffer.readBoolean() ? buffer.readUUID() : null, buffer.readBoolean() ? buffer.readUUID() : null));

    @Override public Type<HistoryRequestPayload> type() { return TYPE; }
}
