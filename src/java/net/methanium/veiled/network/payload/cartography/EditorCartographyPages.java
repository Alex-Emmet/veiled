package net.methanium.veiled.network.payload.cartography;

import java.util.Objects;
import java.util.UUID;
import net.methanium.veiled.Veiled;
import net.methanium.veiled.map.cartography.validation.CartographyLimits;
import net.methanium.veiled.map.cartography.validation.CartographyValidator;
import net.methanium.veiled.network.payload.spatial.LiveMapPagesProtocol;
import net.minecraft.network.FriendlyByteBuf;
import net.minecraft.network.RegistryFriendlyByteBuf;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;

public final class EditorCartographyPages {
    public static final int MAX_ROWS = 12;
    public static final int MAX_BYTES = 80 * 1024;

    public enum Layer {
        ROOT(0), METADATA(Integer.MAX_VALUE), RASTER(Integer.MAX_VALUE), LABELS(Integer.MAX_VALUE), LINKS(Integer.MAX_VALUE),
        REGIONS(Integer.MAX_VALUE), VIEWPORT(0), HEADERS(Integer.MAX_VALUE), HEADER(0);

        private final int limit;
        Layer(int limit) { this.limit = limit; }
        public int limit() { return limit; }
    }

    private EditorCartographyPages() {}

    public record Request(UUID session, long revision, UUID ticket, Layer layer, String page, int offset,
            LiveMapPagesProtocol.Raster viewport)
            implements EditorCartographyQueries.ScopedRequest {
        public static final Type<Request> TYPE = new Type<>(Veiled.id("editor_cartography_pages_request_v2"));
        public static final StreamCodec<RegistryFriendlyByteBuf, Request> CODEC = StreamCodec.of(Request::write, Request::read);

        public Request(UUID session, long revision, UUID ticket, Layer layer, String page, int offset) {
            this(session, revision, ticket, layer, page, offset, null);
        }

        public Request {
            EditorCartographyQueries.validateScope(session, revision, ticket);
            Objects.requireNonNull(layer);
            Objects.requireNonNull(page);
            boolean validPage = switch (layer) {
                case ROOT -> page.isEmpty();
                case METADATA, HEADERS -> page.length() <= CartographyLimits.NAME_LENGTH;
                default -> CartographyValidator.validId(page);
            };
            if (offset < 0 || offset > layer.limit()
                    || (layer == Layer.VIEWPORT) != (viewport != null) || !validPage) {
                throw new IllegalArgumentException("Invalid editor cartography request");
            }
        }

        @Override public Type<Request> type() { return TYPE; }

        private static void write(FriendlyByteBuf out, Request request) {
            EditorCartographyQueries.writeScope(out, request);
            out.writeEnum(request.layer());
            out.writeUtf(request.page(), CartographyLimits.ID_LENGTH);
            out.writeVarInt(request.offset());
            if (request.viewport() != null) LiveMapPagesProtocol.writeRaster(out, request.viewport());
        }

        private static Request read(FriendlyByteBuf in) {
            var scope = EditorCartographyQueries.readScope(in);
            var layer = in.readEnum(Layer.class);
            String page = in.readUtf(CartographyLimits.ID_LENGTH);
            int offset = in.readVarInt();
            return new Request(scope.session(), scope.revision(), scope.ticket(), layer, page, offset,
                layer == Layer.VIEWPORT ? LiveMapPagesProtocol.readRaster(in) : null);
        }

    }

    public record Reply(Request request, byte[] bytes) implements CustomPacketPayload {
        public static final Type<Reply> TYPE = new Type<>(Veiled.id("editor_cartography_pages_reply_v2"));
        public static final StreamCodec<RegistryFriendlyByteBuf, Reply> CODEC = EditorCartographyQueries.replyCodec(
            Request::write, Request::read, Reply::request, reply -> reply.bytes, Reply::new);

        public Reply { bytes = EditorCartographyQueries.checkedReplyBytes(request, bytes); }

        public int byteCount() { return bytes.length; }
        @Override public byte[] bytes() { return bytes.clone(); }
        @Override public Type<Reply> type() { return TYPE; }
    }
}
