package net.methanium.veiled.network.payload.cartography;

import java.util.HashSet;
import java.util.List;
import java.util.Objects;
import java.util.UUID;
import java.util.function.BiConsumer;
import java.util.function.BiFunction;
import java.util.function.Function;
import net.methanium.veiled.Veiled;
import net.methanium.veiled.map.cartography.model.MapWorldRegion;
import net.methanium.veiled.network.codec.cartography.MapWorldRegionCodec;
import net.methanium.veiled.map.cartography.validation.CartographyLimits;
import net.methanium.veiled.map.cartography.validation.CartographyValidator;
import net.methanium.veiled.network.payload.spatial.LiveMapPagesProtocol;
import net.minecraft.network.FriendlyByteBuf;
import net.minecraft.network.RegistryFriendlyByteBuf;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;

public final class EditorCartographyQueries {
    private EditorCartographyQueries() {}

    public sealed interface ScopedRequest extends CustomPacketPayload permits Request, EditorCartographyPages.Request {
        UUID session();
        long revision();
        UUID ticket();
        String page();
    }

    record Scope(UUID session, long revision, UUID ticket) {}

    static void validateScope(UUID session, long revision, UUID ticket) {
        Objects.requireNonNull(session);
        Objects.requireNonNull(ticket);
        if (revision < 0) throw new IllegalArgumentException("Invalid editor cartography revision");
    }

    static void writeScope(FriendlyByteBuf out, ScopedRequest request) {
        out.writeUUID(request.session());
        out.writeVarLong(request.revision());
        out.writeUUID(request.ticket());
    }

    static Scope readScope(FriendlyByteBuf in) {
        return new Scope(in.readUUID(), in.readVarLong(), in.readUUID());
    }

    static <R extends ScopedRequest, P> StreamCodec<RegistryFriendlyByteBuf, P> replyCodec(
            BiConsumer<FriendlyByteBuf, R> write, Function<FriendlyByteBuf, R> read,
            Function<P, R> request, Function<P, byte[]> bytes, BiFunction<R, byte[], P> create) {
        return StreamCodec.of((out, reply) -> {
            write.accept(out, request.apply(reply));
            out.writeByteArray(bytes.apply(reply));
        }, in -> create.apply(read.apply(in), in.readByteArray(EditorCartographyPages.MAX_BYTES)));
    }

    public static final int CATEGORY_ROWS = 24;
    public static final int MAX_CATEGORIES = Integer.MAX_VALUE;

    public static final int MAX_LINK_ROWS = 24;
    public static final int MAX_GRAPH_PAGES = 64;
    public static final int MAX_LINKS = Integer.MAX_VALUE;

    public sealed interface Query permits Viewport, Lookup, Categories, Graph, Links, Inbound, Connections, Regions, Position {}

    public record Graph(List<String> pages) implements Query {
        public Graph {
            pages = List.copyOf(pages);
            if (pages.size() > MAX_GRAPH_PAGES || pages.stream().anyMatch(id -> !CartographyValidator.validId(id))
                    || pages.size() != new HashSet<>(pages).size()) throw new IllegalArgumentException("Invalid graph page window");
        }
    }
    public record Connections(LiveMapPagesProtocol.Connections window) implements Query {}

    public record Regions(int offset) implements Query {
        public Regions {
            if (offset < 0) throw new IllegalArgumentException("Invalid editor region window");
        }
    }

    public record Position(double x, double y, double z, MapWorldRegion replacement) implements Query {
        public Position {
            if (!Double.isFinite(x) || !Double.isFinite(y) || !Double.isFinite(z)
                    || replacement != null && !CartographyValidator.validRegion(replacement))
                throw new IllegalArgumentException("Invalid editor map position");
        }
    }

    public record Links(String search, int offset, int limit) implements Query {
        public Links {
            Objects.requireNonNull(search);
            if (search.length() > CartographyLimits.NAME_LENGTH || offset < 0 || offset >= MAX_LINKS
                    || limit < 1 || limit > MAX_LINK_ROWS)
                throw new IllegalArgumentException("Invalid editor link window");
        }
    }

    public record Inbound(int offset) implements Query {
        public Inbound {
            if (offset < 0 || offset >= MAX_LINKS) throw new IllegalArgumentException("Invalid editor inbound link offset");
        }
    }

    public record Categories(int offset) implements Query {
        public Categories {
            if (offset < 0 || offset >= MAX_CATEGORIES) throw new IllegalArgumentException("Invalid editor category offset");
        }
    }

    public record Viewport(LiveMapPagesProtocol.Overlay window) implements Query {}

    public enum ObjectKind { LABEL, HOTSPOT, REGION }

    public record Lookup(ObjectKind kind, String id) implements Query {
        public Lookup {
            Objects.requireNonNull(kind);
            if (!CartographyValidator.validId(id)) throw new IllegalArgumentException("Invalid editor cartography object identity");
        }
    }

    public record Request(UUID session, long revision, UUID ticket, String page, Query query) implements ScopedRequest {
        public static final Type<Request> TYPE = new Type<>(Veiled.id("editor_cartography_query_v1"));
        public static final StreamCodec<RegistryFriendlyByteBuf, Request> CODEC = StreamCodec.of(Request::write, Request::read);

        public Request {
            validateScope(session, revision, ticket);
            Objects.requireNonNull(query);
            if (!CartographyValidator.validId(page)) throw new IllegalArgumentException("Invalid editor cartography query");
        }

        @Override public Type<Request> type() { return TYPE; }

        private static void write(FriendlyByteBuf out, Request request) {
            writeScope(out, request);
            out.writeUtf(request.page(), CartographyLimits.ID_LENGTH);
            switch (request.query()) {
                case Viewport viewport -> {
                    var window = viewport.window();
                    out.writeByte(0);
                    out.writeVarInt(window.left()).writeVarInt(window.top()).writeVarInt(window.right()).writeVarInt(window.bottom());
                    out.writeDouble(window.zoom()).writeVarInt(window.offset());
                }
                case Categories categories -> out.writeByte(2).writeVarInt(categories.offset());
                case Graph graph -> {
                    out.writeByte(3).writeVarInt(graph.pages().size());
                    graph.pages().forEach(id -> out.writeUtf(id, CartographyLimits.ID_LENGTH));
                }
                case Inbound inbound -> out.writeByte(5).writeVarInt(inbound.offset());
                case Connections connections -> out.writeByte(6).writeVarInt(connections.window().offset()).writeVarInt(connections.window().limit());
                case Regions regions -> out.writeByte(7).writeVarInt(regions.offset());
                case Position position -> {
                    out.writeByte(8);
                    out.writeDouble(position.x()).writeDouble(position.y()).writeDouble(position.z());
                    out.writeBoolean(position.replacement() != null);
                    if (position.replacement() != null) MapWorldRegionCodec.writeRegion(out, position.replacement());
                }
                case Links links -> {
                    out.writeByte(4);
                    out.writeUtf(links.search(), CartographyLimits.NAME_LENGTH);
                    out.writeVarInt(links.offset());
                    out.writeVarInt(links.limit());
                }
                case Lookup lookup -> {
                    out.writeByte(1);
                    out.writeEnum(lookup.kind());
                    out.writeUtf(lookup.id(), CartographyLimits.ID_LENGTH);
                }
            }
        }

        private static Request read(FriendlyByteBuf in) {
            var scope = readScope(in);
            String page = in.readUtf(CartographyLimits.ID_LENGTH);
            Query query = switch (in.readUnsignedByte()) {
                case 0 -> new Viewport(new LiveMapPagesProtocol.Overlay(
                    in.readVarInt(), in.readVarInt(), in.readVarInt(), in.readVarInt(), in.readDouble(), in.readVarInt()));
                case 1 -> new Lookup(in.readEnum(ObjectKind.class), in.readUtf(CartographyLimits.ID_LENGTH));
                case 2 -> new Categories(in.readVarInt());
                case 3 -> {
                    int count = in.readVarInt();
                    if (count < 0 || count > MAX_GRAPH_PAGES) throw new IllegalArgumentException("Invalid graph page count");
                    var pages = new java.util.ArrayList<String>(count);
                    for (int index = 0; index < count; index++) pages.add(in.readUtf(CartographyLimits.ID_LENGTH));
                    yield new Graph(pages);
                }
                case 4 -> new Links(in.readUtf(CartographyLimits.NAME_LENGTH), in.readVarInt(), in.readVarInt());
                case 5 -> new Inbound(in.readVarInt());
                case 6 -> new Connections(new LiveMapPagesProtocol.Connections(in.readVarInt(), in.readVarInt()));
                case 7 -> new Regions(in.readVarInt());
                case 8 -> new Position(in.readDouble(), in.readDouble(), in.readDouble(),
                    in.readBoolean() ? MapWorldRegionCodec.readRegion(in) : null);
                default -> throw new IllegalArgumentException("Unknown editor cartography query");
            };
            return new Request(scope.session(), scope.revision(), scope.ticket(), page, query);
        }
    }

    static byte[] checkedReplyBytes(ScopedRequest request, byte[] bytes) {
        Objects.requireNonNull(request);
        if (bytes.length > EditorCartographyPages.MAX_BYTES) throw new IllegalArgumentException("Editor cartography reply exceeds limit");
        return bytes.clone();
    }

    public record Reply(Request request, byte[] bytes) implements CustomPacketPayload {
        public static final Type<Reply> TYPE = new Type<>(Veiled.id("editor_cartography_query_reply_v1"));
        public static final StreamCodec<RegistryFriendlyByteBuf, Reply> CODEC = replyCodec(
            Request::write, Request::read, Reply::request, reply -> reply.bytes, Reply::new);

        public Reply { bytes = checkedReplyBytes(request, bytes); }

        @Override public byte[] bytes() { return bytes.clone(); }
        @Override public Type<Reply> type() { return TYPE; }
    }
}
