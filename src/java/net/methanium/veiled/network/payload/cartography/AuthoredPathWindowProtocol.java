package net.methanium.veiled.network.payload.cartography;

import java.util.ArrayList;
import java.util.List;
import java.util.Objects;
import java.util.UUID;
import net.methanium.veiled.Veiled;
import net.methanium.veiled.hosting.catalogue.json.StrictJson;
import net.methanium.veiled.map.persistence.AuthoredNavigation.*;
import net.methanium.veiled.map.persistence.PathSourceRepository.Cell;
import net.methanium.veiled.network.payload.cartography.PathSourceWindowProtocol.RequestHeader;
import net.methanium.veiled.network.payload.cartography.PathSourceWindowProtocol.RequestTarget;
import net.methanium.veiled.network.payload.cartography.PathSourceWindowProtocol.Status;
import net.minecraft.network.RegistryFriendlyByteBuf;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;

public final class AuthoredPathWindowProtocol {
    public static final int ROWS = 12;
    private static final int ROW_CHARS = 2048;

    public enum Query {
        SECTIONS(1, Section.class, true),
        ENTRIES(2, EntryRegion.class, true),
        CORRIDORS(3, Corridor.class, false),
        CONTROLS(4, Control.class, false),
        GATES(5, Gate.class, false),
        BINDINGS(6, EntryBinding.class, false);

        private final int tag;
        private final Class<?> rowType;
        private final boolean cell;

        Query(int tag, Class<?> rowType, boolean cell) {
            this.tag = tag;
            this.rowType = rowType;
            this.cell = cell;
        }

        static Query decode(int tag) {
            for (var query : values()) if (query.tag == tag) return query;
            throw new IllegalArgumentException("Invalid authored path query tag");
        }
    }

    private AuthoredPathWindowProtocol() {}

    public record Request(UUID session, long revision, Query query, Cell cell, UUID owner, long after)
            implements CustomPacketPayload, PathSourceWindowProtocol.Window {
        public static final Type<Request> TYPE = new Type<>(Veiled.id("map_editor_authored_window_request_v4"));
        public static final StreamCodec<RegistryFriendlyByteBuf, Request> CODEC = StreamCodec.of(Request::write, Request::read);

        public Request {
            Objects.requireNonNull(query);
            Objects.requireNonNull(session);
            if (revision < 0 || after < -1 || query.cell != (cell != null) || query.cell == (owner != null)) {
                throw new IllegalArgumentException("Invalid authored path window request");
            }
        }

        private static void write(RegistryFriendlyByteBuf buffer, Request request) {
            RequestHeader.write(buffer, request);
            buffer.writeByte(request.query.tag);
            RequestTarget.write(buffer, request.cell, request.owner, request.after);
        }

        private static Request read(RegistryFriendlyByteBuf buffer) {
            var header = RequestHeader.read(buffer);
            var query = Query.decode(buffer.readUnsignedByte());
            var target = RequestTarget.read(buffer, query.cell);
            return new Request(header.session(), header.revision(), query, target.cell(), target.object(), target.after());
        }

        @Override public Type<Request> type() { return TYPE; }
    }

    public record Page(Request request, Status status, long through, boolean exhausted, List<?> rows)
            implements CustomPacketPayload {
        public static final Type<Page> TYPE = new Type<>(Veiled.id("map_editor_authored_window_page_v4"));
        public static final StreamCodec<RegistryFriendlyByteBuf, Page> CODEC = StreamCodec.of(Page::write, Page::read);

        public Page {
            rows = List.copyOf(rows);
            if (!PathSourceWindowProtocol.validProgress(request.after, through, exhausted, status) || rows.size() > ROWS
                    || status != Status.READY && !rows.isEmpty()
                    || rows.stream().anyMatch(row -> !request.query.rowType.isInstance(row))) {
                throw new IllegalArgumentException("Invalid authored path window page");
            }
        }

        public static Page failed(Request request, Status status) {
            return new Page(request, status, request.after, true, List.of());
        }

        private static void write(RegistryFriendlyByteBuf buffer, Page page) {
            Request.write(buffer, page.request);
            buffer.writeByte(switch (page.status) {
                case READY -> 1;
                case STALE -> 2;
                case UNAVAILABLE -> 3;
            });
            buffer.writeVarLong(page.through);
            buffer.writeBoolean(page.exhausted);
            buffer.writeByte(page.rows.size());
            for (var row : page.rows) buffer.writeUtf(StrictJson.GSON.toJson(row), ROW_CHARS);
        }

        private static Page read(RegistryFriendlyByteBuf buffer) {
            var request = Request.read(buffer);
            var status = switch (buffer.readUnsignedByte()) {
                case 1 -> Status.READY;
                case 2 -> Status.STALE;
                case 3 -> Status.UNAVAILABLE;
                default -> throw new IllegalArgumentException("Invalid authored path window status");
            };
            long through = buffer.readVarLong();
            boolean exhausted = buffer.readBoolean();
            int count = buffer.readUnsignedByte();
            if (count > ROWS) throw new IllegalArgumentException("Too many authored path rows");
            var rows = new ArrayList<>();
            for (int i = 0; i < count; i++) {
                rows.add(StrictJson.GSON.fromJson(buffer.readUtf(ROW_CHARS), request.query.rowType));
            }
            return new Page(request, status, through, exhausted, rows);
        }

        @Override public Type<Page> type() { return TYPE; }
    }
}
