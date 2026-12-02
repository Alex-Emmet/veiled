package net.methanium.veiled.network.payload.cartography;

import java.util.UUID;
import net.methanium.veiled.Veiled;
import net.methanium.veiled.map.authoring.MapEditorAction.PathEdit;
import net.methanium.veiled.map.model.MapIds;
import net.methanium.veiled.map.persistence.PathSourceRepository.Outcome;
import net.minecraft.network.RegistryFriendlyByteBuf;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;

public final class PathEditProtocol {
    private static final int MAX_REQUEST_BYTES = 256;

    public record Request(String mapId, long expected, boolean lookupOnly, MapEditorActionPayload edit)
            implements CustomPacketPayload {
        public static final Type<Request> TYPE = new Type<>(Veiled.id("path_edit_v1"));
        public static final StreamCodec<RegistryFriendlyByteBuf, Request> CODEC = StreamCodec.of(
            (buffer, request) -> {
                buffer.writeUtf(request.mapId(), MapIds.MAX_LENGTH);
                buffer.writeVarLong(request.expected());
                buffer.writeBoolean(request.lookupOnly());
                MapEditorActionPayload.CODEC.encode(buffer, request.edit());
            },
            buffer -> {
                if (buffer.readableBytes() > MAX_REQUEST_BYTES) throw new IllegalArgumentException("Oversized path edit request");
                return new Request(buffer.readUtf(MapIds.MAX_LENGTH), buffer.readVarLong(), buffer.readBoolean(),
                    MapEditorActionPayload.readPathEdit(buffer));
            });

        public Request {
            if (!MapIds.valid(mapId) || expected < 0 || edit.revision() < 0 || !(edit.action() instanceof PathEdit)) {
                throw new IllegalArgumentException("Invalid path edit request");
            }
        }

        @Override public Type<Request> type() { return TYPE; }
    }

    public enum Status {
        APPLIED, HEAD_CONFLICT, INVALID_EDIT, ID_CONFLICT, TOO_LARGE, UNAUTHORIZED, STALE_SESSION, STALE_EDITOR,
        BUSY, UNKNOWN, NO_RECEIPT, REJECTED
    }

    public record Ack(UUID session, UUID operation, long expected, Status status, long observed, long committed)
            implements CustomPacketPayload {
        public static final Type<Ack> TYPE = new Type<>(Veiled.id("path_edit_ack_v1"));
        public static final StreamCodec<RegistryFriendlyByteBuf, Ack> CODEC = StreamCodec.of(
            (buffer, ack) -> {
                buffer.writeUUID(ack.session());
                buffer.writeUUID(ack.operation());
                buffer.writeVarLong(ack.expected());
                buffer.writeEnum(ack.status());
                buffer.writeVarLong(ack.observed());
                buffer.writeVarLong(ack.committed());
            }, buffer -> new Ack(buffer.readUUID(), buffer.readUUID(), buffer.readVarLong(), buffer.readEnum(Status.class),
                buffer.readVarLong(), buffer.readVarLong()));

        public Ack {
            if (expected < 0 || observed < -1 || committed < -1 || (status == Status.APPLIED) != (committed >= 0)
                    || committed >= 0 && committed < observed) {
                throw new IllegalArgumentException("Invalid path edit acknowledgement");
            }
        }

        public static Ack received(Request request, Outcome receipt) {
            var status = switch (receipt.kind()) {
                case APPLIED -> Status.APPLIED;
                case HEAD_CONFLICT -> Status.HEAD_CONFLICT;
                case INVALID_EDIT -> Status.INVALID_EDIT;
            };
            return new Ack(request.edit().sessionId(), request.edit().operationId(), request.expected(), status,
                receipt.observed().ordinal(), receipt.committed().map(revision -> revision.ordinal()).orElse(-1L));
        }

        public static Ack status(Request request, Status status) {
            return new Ack(request.edit().sessionId(), request.edit().operationId(), request.expected(), status, -1, -1);
        }

        @Override public Type<Ack> type() { return TYPE; }
    }

    private PathEditProtocol() {}
}
