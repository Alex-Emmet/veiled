package net.methanium.veiled.network.history;

import java.util.UUID;
import net.methanium.veiled.Veiled;
import net.minecraft.network.RegistryFriendlyByteBuf;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;

public record HistoryPagePayload(UUID matchId, HistoryHead head, long requestId, UUID nextCursor,
        Status status, UUID continuation, byte[] body) implements CustomPacketPayload {
    public enum Status {
        MORE, FRAGMENT, COMPLETE, RESET_REQUIRED, ENTRY_TOO_LARGE, BUSY;

        boolean hasCursor() { return this == MORE || this == FRAGMENT; }
    }

    public static final Type<HistoryPagePayload> TYPE = new Type<>(Veiled.id("history_page"));
    public static final StreamCodec<RegistryFriendlyByteBuf, HistoryPagePayload> CODEC =
        StreamCodec.of((buffer, payload) -> {
            buffer.writeUUID(payload.matchId());
            payload.head().write(buffer);
            buffer.writeVarLong(payload.requestId());
            buffer.writeEnum(payload.status());
            if (payload.status().hasCursor()) buffer.writeUUID(payload.nextCursor());
            if (payload.status() == Status.COMPLETE) buffer.writeUUID(payload.continuation());
            buffer.writeByteArray(payload.body);
        }, buffer -> {
            var match = buffer.readUUID();
            var head = HistoryHead.read(buffer);
            long request = buffer.readVarLong();
            var status = buffer.readEnum(Status.class);
            var next = status.hasCursor() ? buffer.readUUID() : null;
            var continuation = status == Status.COMPLETE ? buffer.readUUID() : null;
            return new HistoryPagePayload(match, head, request, next, status, continuation, readBody(buffer));
        });

    public HistoryPagePayload {
        if (body.length > HistoryTransportLimits.PAGE_BYTES || status.hasCursor() != (nextCursor != null)
                || (status == Status.COMPLETE) != (continuation != null)) {
            throw new IllegalArgumentException("Invalid history page");
        }
        body = body.clone();
    }

    private static byte[] readBody(RegistryFriendlyByteBuf buffer) {
        int size = buffer.readVarInt();
        if (size < 0 || size > HistoryTransportLimits.PAGE_BYTES || size > buffer.readableBytes()) {
            throw new IllegalArgumentException("Invalid history page size");
        }
        var body = new byte[size];
        buffer.readBytes(body);
        return body;
    }

    @Override public byte[] body() { return body.clone(); }
    @Override public Type<HistoryPagePayload> type() { return TYPE; }
}
