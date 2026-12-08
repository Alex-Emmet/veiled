package net.methanium.veiled.network.payload.spatial;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Objects;
import java.util.UUID;
import net.methanium.veiled.Veiled;
import net.methanium.veiled.map.cartography.model.MapPoint;
import net.methanium.veiled.map.cartography.raster.RasterPageAddress;
import net.methanium.veiled.map.cartography.validation.CartographyLimits;
import net.methanium.veiled.map.cartography.validation.CartographyValidator;
import net.methanium.veiled.network.codec.cartography.MapElementCodec;
import net.minecraft.network.FriendlyByteBuf;
import net.minecraft.network.RegistryFriendlyByteBuf;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;

public final class LiveMapPagesProtocol {
    public static final int MAX_ROOT_BYTES = 48 * 1024;
    public static final int MAX_PAGE_BYTES = 80 * 1024;
    public static final int MAX_TILES = 12;
    public static final int MAX_OVERLAYS = 24;
    public static final int MAX_CONNECTIONS = 32;

    private LiveMapPagesProtocol() {}

    public record Scope(UUID context, long sequence, long revision, UUID document) {
        public Scope {
            Objects.requireNonNull(context);
            Objects.requireNonNull(document);
            if (sequence < 1 || revision < 0) throw new IllegalArgumentException("Invalid live map scope");
        }

        void write(FriendlyByteBuf out) {
            out.writeUUID(context);
            out.writeVarLong(sequence);
            out.writeVarLong(revision);
            out.writeUUID(document);
        }

        static Scope read(FriendlyByteBuf in) {
            return new Scope(in.readUUID(), in.readVarLong(), in.readVarLong(), in.readUUID());
        }
    }

    public record Root(Scope scope, byte[] bytes) implements CustomPacketPayload {
        public static final Type<Root> TYPE = new Type<>(Veiled.id("live_map_root_v3"));
        public static final StreamCodec<RegistryFriendlyByteBuf, Root> CODEC = StreamCodec.of((out, payload) -> {
            payload.scope.write(out);
            out.writeByteArray(payload.bytes);
        }, in -> new Root(Scope.read(in), in.readByteArray(MAX_ROOT_BYTES)));

        public Root {
            Objects.requireNonNull(scope);
            bytes = copyPayload(bytes, 1, MAX_ROOT_BYTES);
        }

        @Override public byte[] bytes() { return bytes.clone(); }
        @Override public Type<Root> type() { return TYPE; }
    }

    public sealed interface Query permits Raster, Overlay, Connections, Location, Diagnostics, Headers, Header, HotspotHit {}

    public record Headers(String search, int offset) implements Query {
        public Headers {
            if (search == null || search.length() > CartographyLimits.NAME_LENGTH || offset < 0)
                throw new IllegalArgumentException("Invalid live map header window");
        }
    }

    public record Header(String id) implements Query {
        public Header {
            if (!CartographyValidator.validId(id)) throw new IllegalArgumentException("Invalid live map header ID");
        }
    }

    public record Raster(List<RasterPageAddress> positions) implements Query {
        public Raster {
            positions = List.copyOf(positions);
            if (positions.isEmpty() || positions.size() > MAX_TILES || new HashSet<>(positions).size() != positions.size()
                    || positions.size() > 1 && positions.stream().anyMatch(position -> position.detail() >= 4)) {
                throw new IllegalArgumentException("Invalid live raster batch");
            }
        }
    }

    public record Overlay(int left, int top, int right, int bottom, double zoom, int offset) implements Query {
        public Overlay {
            int max = CartographyLimits.PAGE_DIMENSION;
            if (left < 0 || top < 0 || right < left || bottom < top || right > max || bottom > max
                    || !Double.isFinite(zoom) || zoom < 1.0 / max
                    || offset < 0) {
                throw new IllegalArgumentException("Invalid live overlay window");
            }
        }
    }

    public record Connections(int offset, int limit) implements Query {
        public Connections {
            if (offset < 0 || limit < 1 || limit > MAX_CONNECTIONS)
                throw new IllegalArgumentException("Invalid live connection window");
        }
    }

    public record Location() implements Query {}
    public record Diagnostics(List<String> pageIds) implements Query {
        public Diagnostics {
            pageIds = List.copyOf(pageIds);
            if (pageIds.isEmpty() || pageIds.size() > CartographyLimits.PAGE_HEADER_WINDOW
                    || new HashSet<>(pageIds).size() != pageIds.size()
                    || pageIds.stream().anyMatch(id -> !CartographyValidator.validId(id)))
                throw new IllegalArgumentException("Invalid diagnostics page window");
        }
    }
    public record HotspotHit(MapPoint point, int offset) implements Query {
        public HotspotHit {
            if (!CartographyValidator.validPoint(point) || offset < 0)
                throw new IllegalArgumentException("Invalid live hotspot request");
        }
    }

    public record Request(Scope scope, UUID view, long generation, long serial, String page, Query query)
            implements CustomPacketPayload {
        public static final Type<Request> TYPE = new Type<>(Veiled.id("live_map_page_request_v3"));
        public static final StreamCodec<RegistryFriendlyByteBuf, Request> CODEC = StreamCodec.of((out, payload) -> {
            writeTicket(out, payload.scope, payload.view, payload.generation, payload.serial);
            out.writeUtf(payload.page, CartographyLimits.ID_LENGTH);
            writeQuery(out, payload.query);
        }, in -> new Request(Scope.read(in), in.readUUID(), in.readVarLong(), in.readVarLong(),
            in.readUtf(CartographyLimits.ID_LENGTH), readQuery(in)));

        public Request {
            Objects.requireNonNull(scope);
            Objects.requireNonNull(view);
            Objects.requireNonNull(query);
            if (generation < 1 || serial < 1 || !CartographyValidator.validId(page)) {
                throw new IllegalArgumentException("Invalid live map page request");
            }
        }

        @Override public Type<Request> type() { return TYPE; }
    }

    public record Reply(Scope scope, UUID view, long generation, long serial, byte[] bytes) implements CustomPacketPayload {
        public static final Type<Reply> TYPE = new Type<>(Veiled.id("live_map_page_v3"));
        public static final StreamCodec<RegistryFriendlyByteBuf, Reply> CODEC = StreamCodec.of((out, payload) -> {
            writeTicket(out, payload.scope, payload.view, payload.generation, payload.serial);
            out.writeByteArray(payload.bytes);
        }, in -> new Reply(Scope.read(in), in.readUUID(), in.readVarLong(), in.readVarLong(), in.readByteArray(MAX_PAGE_BYTES)));

        public Reply {
            Objects.requireNonNull(scope);
            Objects.requireNonNull(view);
            if (generation < 1 || serial < 1) throw new IllegalArgumentException("Invalid live map page");
            bytes = copyPayload(bytes, 0, MAX_PAGE_BYTES);
        }

        @Override public byte[] bytes() { return bytes.clone(); }
        public int length() { return bytes.length; }
        @Override public Type<Reply> type() { return TYPE; }
    }

    public record Cancel(Scope scope, UUID view, long generation, long serial) implements CustomPacketPayload {
        public static final Type<Cancel> TYPE = new Type<>(Veiled.id("live_map_view_cancel_v3"));
        public static final StreamCodec<RegistryFriendlyByteBuf, Cancel> CODEC = StreamCodec.of((out, payload) -> {
            writeTicket(out, payload.scope, payload.view, payload.generation, payload.serial);
        }, in -> new Cancel(Scope.read(in), in.readUUID(), in.readVarLong(), in.readVarLong()));

        public Cancel {
            Objects.requireNonNull(scope);
            Objects.requireNonNull(view);
            if (generation < 1 || serial < 1) throw new IllegalArgumentException("Invalid live map cancellation");
        }

        @Override public Type<Cancel> type() { return TYPE; }
    }

    private static byte[] copyPayload(byte[] bytes, int minimum, int maximum) {
        if (bytes.length < minimum || bytes.length > maximum) throw new IllegalArgumentException("Invalid live map payload length");
        return bytes.clone();
    }

    private static void writeTicket(FriendlyByteBuf out, Scope scope, UUID view, long generation, long serial) {
        scope.write(out);
        out.writeUUID(view);
        out.writeVarLong(generation);
        out.writeVarLong(serial);
    }

    private static void writeQuery(FriendlyByteBuf out, Query query) {
        switch (query) {
            case Raster raster -> {
                out.writeByte(0);
                writeRaster(out, raster);
            }
            case Overlay overlay -> {
                out.writeByte(1).writeVarInt(overlay.left).writeVarInt(overlay.top).writeVarInt(overlay.right).writeVarInt(overlay.bottom);
                out.writeDouble(overlay.zoom).writeVarInt(overlay.offset);
            }
            case Connections links -> out.writeByte(2).writeVarInt(links.offset).writeVarInt(links.limit);
            case Location ignored -> out.writeByte(3);
            case Diagnostics diagnostics -> {
                out.writeByte(4).writeVarInt(diagnostics.pageIds().size());
                for (String id : diagnostics.pageIds()) out.writeUtf(id, CartographyLimits.ID_LENGTH);
            }
            case Headers headers -> out.writeByte(5).writeUtf(headers.search(), CartographyLimits.NAME_LENGTH).writeVarInt(headers.offset());
            case Header header -> out.writeByte(6).writeUtf(header.id(), CartographyLimits.ID_LENGTH);
            case HotspotHit hit -> out.writeByte(7).writeDouble(hit.point().x()).writeDouble(hit.point().y()).writeVarInt(hit.offset());
        }
    }

    private static Query readQuery(FriendlyByteBuf in) {
        return switch (in.readUnsignedByte()) {
            case 0 -> readRaster(in);
            case 1 -> new Overlay(in.readVarInt(), in.readVarInt(), in.readVarInt(), in.readVarInt(), in.readDouble(), in.readVarInt());
            case 2 -> new Connections(in.readVarInt(), in.readVarInt());
            case 3 -> new Location();
            case 4 -> readDiagnostics(in);
            case 5 -> new Headers(in.readUtf(CartographyLimits.NAME_LENGTH), in.readVarInt());
            case 6 -> new Header(in.readUtf(CartographyLimits.ID_LENGTH));
            case 7 -> new HotspotHit(new MapPoint(in.readDouble(), in.readDouble()), in.readVarInt());
            default -> throw new IllegalArgumentException("Unknown live map query");
        };
    }
    private static Diagnostics readDiagnostics(FriendlyByteBuf in) {
        int count = MapElementCodec.count(in, CartographyLimits.PAGE_HEADER_WINDOW);
        var pageIds = new ArrayList<String>(count);
        for (int i = 0; i < count; i++) pageIds.add(in.readUtf(CartographyLimits.ID_LENGTH));
        return new Diagnostics(pageIds);
    }

    public static void writeRaster(FriendlyByteBuf out, Raster raster) {
        out.writeVarInt(raster.positions.size());
        for (var position : raster.positions) out.writeVarInt(position.x()).writeVarInt(position.y()).writeByte(position.detail());
    }

    public static Raster readRaster(FriendlyByteBuf in) {
        int count = MapElementCodec.count(in, MAX_TILES);
        var positions = new ArrayList<RasterPageAddress>(count);
        for (int i = 0; i < count; i++) positions.add(new RasterPageAddress(in.readVarInt(), in.readVarInt(), in.readUnsignedByte()));
        return new Raster(positions);
    }

}
