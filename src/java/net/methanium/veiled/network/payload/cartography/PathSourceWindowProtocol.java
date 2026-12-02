package net.methanium.veiled.network.payload.cartography;

import java.util.Objects;
import java.util.UUID;
import net.methanium.veiled.Veiled;
import net.methanium.veiled.map.persistence.PathSourceRepository.Cell;
import net.minecraft.network.RegistryFriendlyByteBuf;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;

public final class PathSourceWindowProtocol {
    public static final int ROWS_PER_QUERY = 48;
    public static final int LINKS_PER_QUERY = 12;

    public enum Kind {
        CELL, POINT, INCIDENT, APPROACHES, POLICY, CELL_LINKS;

        boolean usesCell() { return this == CELL || this == CELL_LINKS; }
    }
    public enum Status { READY, STALE, UNAVAILABLE }

    private PathSourceWindowProtocol() {}

    public record Request(UUID session, long revision, Kind kind, Cell cell, UUID object, long after)
            implements CustomPacketPayload {
        public static final Type<Request> TYPE = new Type<>(Veiled.id("map_editor_path_window_request_v3"));
        public static final StreamCodec<RegistryFriendlyByteBuf, Request> CODEC = StreamCodec.of(Request::write, Request::read);

        public Request {
            Objects.requireNonNull(session);
            Objects.requireNonNull(kind);
            if (revision < 0 || after < -1 || kind == Kind.POINT && after != -1
                    || kind.usesCell() != (cell != null) || kind.usesCell() == (object != null)) {
                throw new IllegalArgumentException("Invalid path source query");
            }
        }

        private static void write(RegistryFriendlyByteBuf buffer, Request request) {
            buffer.writeUUID(request.session);
            buffer.writeVarLong(request.revision);
            buffer.writeEnum(request.kind);
            if (request.kind.usesCell()) {
                buffer.writeVarLong(request.cell.x());
                buffer.writeVarLong(request.cell.y());
                buffer.writeVarLong(request.cell.z());
            } else {
                buffer.writeUUID(request.object);
            }
            buffer.writeVarLong(request.after);
        }

        private static Request read(RegistryFriendlyByteBuf buffer) {
            UUID session = buffer.readUUID();
            long revision = buffer.readVarLong();
            Kind kind = buffer.readEnum(Kind.class);
            if (kind.usesCell()) {
                var cell = new Cell(buffer.readVarLong(), buffer.readVarLong(), buffer.readVarLong());
                return new Request(session, revision, kind, cell, null, buffer.readVarLong());
            }
            return new Request(session, revision, kind, null, buffer.readUUID(), buffer.readVarLong());
        }

        @Override public Type<Request> type() { return TYPE; }
    }

    public record Page(Request request, Status status, long through, boolean exhausted, byte[] bytes)
            implements CustomPacketPayload {
        public static final Type<Page> TYPE = new Type<>(Veiled.id("map_editor_path_window_page_v3"));
        public static final StreamCodec<RegistryFriendlyByteBuf, Page> CODEC = StreamCodec.of(Page::write, Page::read);

        public Page {
            Objects.requireNonNull(request);
            Objects.requireNonNull(status);
            if (through < request.after || !exhausted && through == request.after
                    || status != Status.READY && (!exhausted || through != request.after || bytes.length != 0)
                    || status == Status.READY && bytes.length == 0 || bytes.length > PathSourceProtocol.CHUNK_BYTES) {
                throw new IllegalArgumentException("Invalid path source window page");
            }
            bytes = bytes.clone();
        }

        public static Page failed(Request request, Status status) {
            return new Page(request, status, request.after, true, new byte[0]);
        }

        private static void write(RegistryFriendlyByteBuf buffer, Page page) {
            Request.write(buffer, page.request);
            buffer.writeEnum(page.status);
            buffer.writeVarLong(page.through);
            buffer.writeBoolean(page.exhausted);
            buffer.writeByteArray(page.bytes);
        }

        private static Page read(RegistryFriendlyByteBuf buffer) {
            return new Page(Request.read(buffer), buffer.readEnum(Status.class), buffer.readVarLong(),
                buffer.readBoolean(), buffer.readByteArray(PathSourceProtocol.CHUNK_BYTES));
        }

        @Override public byte[] bytes() { return bytes.clone(); }
        @Override public Type<Page> type() { return TYPE; }
    }
}
