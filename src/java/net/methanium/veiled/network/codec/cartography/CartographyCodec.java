package net.methanium.veiled.network.codec.cartography;

import net.methanium.veiled.map.cartography.model.*;
import net.methanium.veiled.map.cartography.raster.*;
import net.methanium.veiled.map.cartography.validation.*;

import net.methanium.veiled.network.*;
import net.methanium.veiled.network.codec.cartography.*;
import net.methanium.veiled.network.codec.common.*;
import net.methanium.veiled.network.codec.gameplay.*;
import net.methanium.veiled.network.codec.reference.*;
import net.methanium.veiled.network.codec.setup.*;
import net.methanium.veiled.network.payload.gameplay.action.*;
import net.methanium.veiled.network.payload.gameplay.feedback.*;
import net.methanium.veiled.network.payload.gameplay.meeting.*;
import net.methanium.veiled.network.payload.gameplay.shop.*;
import net.methanium.veiled.network.payload.gameplay.spatial.*;
import net.methanium.veiled.network.payload.setup.map.*;
import net.methanium.veiled.network.payload.setup.room.*;
import net.methanium.veiled.network.payload.setup.roster.*;
import net.methanium.veiled.network.payload.setup.settings.*;
import net.methanium.veiled.network.payload.setup.snapshot.*;
import net.methanium.veiled.network.projection.gameplay.*;
import net.methanium.veiled.network.projection.reference.*;
import net.methanium.veiled.network.receiver.documents.*;
import net.methanium.veiled.network.receiver.gameplay.*;
import net.methanium.veiled.network.receiver.inventory.*;
import net.methanium.veiled.network.receiver.mapeditor.*;
import net.methanium.veiled.network.receiver.photography.*;
import net.methanium.veiled.network.receiver.setup.*;
import net.methanium.veiled.network.receiver.spatial.*;


import io.netty.buffer.Unpooled;
import java.util.ArrayList;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.HexFormat;
import net.minecraft.network.FriendlyByteBuf;

public final class CartographyCodec {
    private CartographyCodec() {}

    public static byte[] encode(CartographyDefinition book) {
        CartographyValidator.requireValid(book);
        var buffer = new FriendlyByteBuf(Unpooled.buffer());
        try {
            CartographyWireHeader.write(buffer, book.basePageId(), book.automaticPageSelection(), book.fallback(), book.palette());
            buffer.writeVarInt(book.pages().size());
            for (MapPage page : book.pages()) {
                MapPageHeader.write(buffer, page);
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
            var header = CartographyWireHeader.read(buffer);
            int count = MapElementCodec.count(buffer, CartographyLimits.PAGES);
            var pages = new ArrayList<MapPage>(count);
            for (int i = 0; i < count; i++) {
                var pageHeader = MapPageHeader.read(buffer);
                PixelLayer pixels = PixelCodec.readLayer(buffer);
                var drawing = MapElementCodec.readElements(buffer);
                int regions = MapElementCodec.count(buffer, CartographyLimits.HOTSPOTS);
                var hotspots = new ArrayList<MapHotspot>(regions);
                for (int j = 0; j < regions; j++) hotspots.add(MapHotspotCodec.read(buffer));
                pages.add(new MapPage(pageHeader.id(), pageHeader.name(), pageHeader.width(), pageHeader.height(), pageHeader.projection(), new MapDrawing(pixels, drawing), hotspots, MapWorldRegionCodec.read(buffer)));
            }
            if (buffer.isReadable()) throw new IllegalArgumentException("Trailing cartography bytes");
            var book = new CartographyDefinition(header.basePageId(), header.automaticPageSelection(), header.fallback(), pages, header.palette());
            CartographyValidator.requireValid(book); return book;
        } finally { buffer.release(); }
    }

    public static String hash(byte[] bytes) {
        try { return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(bytes)); }
        catch (NoSuchAlgorithmException impossible) { throw new AssertionError(impossible); }
    }
}
