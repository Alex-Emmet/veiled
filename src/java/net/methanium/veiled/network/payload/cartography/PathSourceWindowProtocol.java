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

    public interface Window {
        UUID session();
        long revision();
        Cell cell();
    }

    record RequestHeader(UUID session, long revision) {
        static void write(RegistryFriendlyByteBuf buffer, Window request) {
            buffer.writeUUID(request.session());
            buffer.writeVarLong(request.revision());
        }

        static RequestHeader read(RegistryFriendlyByteBuf buffer) {
            return new RequestHeader(buffer.readUUID(), buffer.readVarLong());
        }
    }

    record RequestTarget(Cell cell, UUID object, long after) {
        static void write(RegistryFriendlyByteBuf buffer, Cell cell, UUID object, long after) {
            if (cell != null) {
                buffer.writeVarLong(cell.x());
                buffer.writeVarLong(cell.y());
                buffer.writeVarLong(cell.z());
            } else {
                buffer.writeUUID(object);
            }
            buffer.writeVarLong(after);
        }

        static RequestTarget read(RegistryFriendlyByteBuf buffer, boolean usesCell) {
            if (usesCell) {
                var cell = new Cell(buffer.readVarLong(), buffer.readVarLong(), buffer.readVarLong());
                return new RequestTarget(cell, null, buffer.readVarLong());
            }
            return new RequestTarget(null, buffer.readUUID(), buffer.readVarLong());
        }
    }

    static boolean validProgress(long after, long through, boolean exhausted, Status status) {
        Objects.requireNonNull(status);
        return through >= after && (exhausted || through > after)
            && (status == Status.READY || exhausted && through == after);
    }

    private PathSourceWindowProtocol() {}

    public record Request(UUID session, long revision, Kind kind, Cell cell, UUID object, long after)
            implements CustomPacketPayload, Window {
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
            RequestHeader.write(buffer, request);
            buffer.writeEnum(request.kind);
            RequestTarget.write(buffer, request.cell, request.object, request.after);
        }

        private static Request read(RegistryFriendlyByteBuf buffer) {
            var header = RequestHeader.read(buffer);
            var kind = buffer.readEnum(Kind.class);
            var target = RequestTarget.read(buffer, kind.usesCell());
            return new Request(header.session(), header.revision(), kind, target.cell(), target.object(), target.after());
        }

        @Override public Type<Request> type() { return TYPE; }
    }

    public record Page(Request request, Status status, long through, boolean exhausted, byte[] bytes)
            implements CustomPacketPayload {
        public static final Type<Page> TYPE = new Type<>(Veiled.id("map_editor_path_window_page_v3"));
        public static final StreamCodec<RegistryFriendlyByteBuf, Page> CODEC = StreamCodec.of(Page::write, Page::read);

        public Page {
            if (!validProgress(request.after, through, exhausted, status)
                    || status != Status.READY && bytes.length != 0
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
