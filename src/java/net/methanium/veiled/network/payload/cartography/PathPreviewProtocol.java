package net.methanium.veiled.network.payload.cartography;

import java.util.ArrayList;
import java.util.UUID;
import net.methanium.veiled.Veiled;
import net.methanium.veiled.map.navigation.CompiledPathPreview;
import net.methanium.veiled.map.navigation.CompiledPathPreview.Cell;
import net.methanium.veiled.map.navigation.CompiledPathPreview.Piece;
import net.methanium.veiled.network.codec.cartography.PathPreviewPieces;
import net.minecraft.network.RegistryFriendlyByteBuf;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;

public final class PathPreviewProtocol {
    public static final int PAGE_BYTES = 128 + CompiledPathPreview.PIECES_PER_PAGE * CompiledPathPreview.MAX_PIECE_BYTES;

    private PathPreviewProtocol() {}

    public record Request(UUID session, UUID preview, Cell cell, long sequence) implements CustomPacketPayload {
        public static final Type<Request> TYPE = new Type<>(Veiled.id("map_editor_path_preview_request_v3"));
        public static final StreamCodec<RegistryFriendlyByteBuf, Request> CODEC = StreamCodec.of(Request::write, Request::read);

        public Request {
            if (sequence < 0) throw new IllegalArgumentException("Invalid path preview sequence");
        }

        private static void write(RegistryFriendlyByteBuf buffer, Request request) {
            buffer.writeUUID(request.session);
            buffer.writeUUID(request.preview);
            buffer.writeVarInt(request.cell.x());
            buffer.writeVarInt(request.cell.y());
            buffer.writeVarInt(request.cell.z());
            buffer.writeVarLong(request.sequence);
        }

        private static Request read(RegistryFriendlyByteBuf buffer) {
            return new Request(buffer.readUUID(), buffer.readUUID(),
                new Cell(buffer.readVarInt(), buffer.readVarInt(), buffer.readVarInt()), buffer.readVarLong());
        }

        @Override public Type<? extends CustomPacketPayload> type() { return TYPE; }
    }

    public record Page(Request request, CompiledPathPreview.Page page) implements CustomPacketPayload {
        public static final Type<Page> TYPE = new Type<>(Veiled.id("map_editor_path_preview_page_v4"));
        public static final StreamCodec<RegistryFriendlyByteBuf, Page> CODEC = StreamCodec.of(Page::write, Page::read);

        private static void write(RegistryFriendlyByteBuf buffer, Page value) {
            Request.write(buffer, value.request);
            buffer.writeBoolean(value.page.more());
            buffer.writeByte(value.page.pieces().size());
            for (var piece : value.page.pieces()) PathPreviewPieces.write(buffer, piece);
        }

        private static Page read(RegistryFriendlyByteBuf buffer) {
            if (buffer.readableBytes() > PAGE_BYTES) throw new IllegalArgumentException("Oversized path preview page");
            var request = Request.read(buffer);
            boolean more = buffer.readBoolean();
            int count = buffer.readUnsignedByte();
            if (count > CompiledPathPreview.PIECES_PER_PAGE || count > buffer.readableBytes() / 100)
                throw new IllegalArgumentException("Invalid path preview piece count");

            var pieces = new ArrayList<Piece>(count);
            for (int i = 0; i < count; i++) pieces.add(PathPreviewPieces.read(buffer));
            return new Page(request, new CompiledPathPreview.Page(pieces, more));
        }

        @Override public Type<? extends CustomPacketPayload> type() { return TYPE; }
    }
}
