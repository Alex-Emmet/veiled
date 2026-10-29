package net.methanium.veiled.network;

import io.netty.buffer.Unpooled;
import java.util.ArrayList;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.HexFormat;
import net.methanium.veiled.map.cartography.*;
import net.minecraft.network.FriendlyByteBuf;

public final class CartographyCodec {
    private CartographyCodec() {}

    public static byte[] encode(CartographyDefinition book) {
        CartographyValidator.requireValid(book);
        var buffer = new FriendlyByteBuf(Unpooled.buffer());
        try {
            buffer.writeUtf(book.basePageId(), CartographyLimits.ID_LENGTH);
            buffer.writeBoolean(book.automaticPageSelection()); buffer.writeEnum(book.fallback());
            MapPaletteCodec.write(buffer, book.palette());
            buffer.writeVarInt(book.pages().size());
            for (MapPage page : book.pages()) {
                buffer.writeUtf(page.id(), CartographyLimits.ID_LENGTH); buffer.writeUtf(page.displayName(), CartographyLimits.NAME_LENGTH);
                buffer.writeVarInt(page.width()); buffer.writeVarInt(page.height()); MapProjectionCodec.write(buffer, page.projection());
                PixelCodec.writeLayer(buffer, page.drawing().pixels());
                buffer.writeVarInt(page.drawing().elements().size());
                page.drawing().elements().forEach(element -> MapElementCodec.write(buffer, element));
                buffer.writeVarInt(page.hotspots().size()); page.hotspots().forEach(hotspot -> MapHotspotCodec.write(buffer, hotspot));
                MapWorldRegionCodec.write(buffer, page.worldRegions());
                if (buffer.readableBytes() > CartographyLimits.DOCUMENT_BYTES) throw CartographyValidator.invalid("size");
            }
            byte[] bytes = new byte[buffer.readableBytes()]; buffer.readBytes(bytes); return bytes;
        } finally { buffer.release(); }
    }

    public static CartographyDefinition decode(byte[] bytes) {
        if (bytes.length > CartographyLimits.DOCUMENT_BYTES) throw CartographyValidator.invalid("size");
        var buffer = new FriendlyByteBuf(Unpooled.wrappedBuffer(bytes));
        try {
            String base = buffer.readUtf(CartographyLimits.ID_LENGTH);
            boolean automatic = buffer.readBoolean();
            var fallback = buffer.readEnum(CartographyDefinition.PageFallback.class);
            var palette = MapPaletteCodec.read(buffer);
            int count = MapElementCodec.count(buffer, CartographyLimits.PAGES);
            var pages = new ArrayList<MapPage>(count);
            for (int i = 0; i < count; i++) {
                String id = buffer.readUtf(CartographyLimits.ID_LENGTH), name = buffer.readUtf(CartographyLimits.NAME_LENGTH);
                int width = MapElementCodec.count(buffer, CartographyLimits.PAGE_DIMENSION), height = MapElementCodec.count(buffer, CartographyLimits.PAGE_DIMENSION);
                MapProjection projection = MapProjectionCodec.read(buffer);
                PixelLayer pixels = PixelCodec.readLayer(buffer);
                int elements = MapElementCodec.count(buffer, CartographyLimits.ELEMENTS);
                var drawing = new ArrayList<MapElement>(elements);
                for (int j = 0; j < elements; j++) drawing.add(MapElementCodec.read(buffer));
                int regions = MapElementCodec.count(buffer, CartographyLimits.HOTSPOTS);
                var hotspots = new ArrayList<MapHotspot>(regions);
                for (int j = 0; j < regions; j++) hotspots.add(MapHotspotCodec.read(buffer));
                pages.add(new MapPage(id, name, width, height, projection, new MapDrawing(pixels, drawing), hotspots, MapWorldRegionCodec.read(buffer)));
            }
            if (buffer.isReadable()) throw new IllegalArgumentException("Trailing cartography bytes");
            var book = new CartographyDefinition(base, automatic, fallback, pages, palette);
            CartographyValidator.requireValid(book); return book;
        } finally { buffer.release(); }
    }

    public static String hash(byte[] bytes) {
        try { return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(bytes)); }
        catch (NoSuchAlgorithmException impossible) { throw new AssertionError(impossible); }
    }
}
