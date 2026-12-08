package net.methanium.veiled.network.codec.cartography;

import io.netty.buffer.Unpooled;
import java.util.ArrayList;
import net.methanium.veiled.map.cartography.model.CartographyDelta;
import net.methanium.veiled.map.cartography.model.MapDrawing;
import net.methanium.veiled.map.cartography.model.MapHotspot;
import net.methanium.veiled.map.cartography.model.MapPage;
import net.methanium.veiled.map.cartography.model.MapWorldRegion;
import net.methanium.veiled.map.cartography.raster.PixelLayer;
import net.methanium.veiled.map.cartography.validation.CartographyLimits;
import net.methanium.veiled.map.cartography.validation.CartographyValidator;
import net.minecraft.network.FriendlyByteBuf;

public final class CartographyDeltaCodec {
    private CartographyDeltaCodec() {}

    /** Large bulk edits use the existing fragmented snapshot transfer instead. */
    public static byte[] encode(CartographyDelta delta) {
        var buffer = new FriendlyByteBuf(Unpooled.buffer());
        try {
            CartographyWireHeader.write(buffer, delta.basePageId(), delta.automaticPageSelection(), delta.fallback(), delta.palette());
            buffer.writeVarInt(delta.pageIds().size());
            delta.pageIds().forEach(id -> buffer.writeUtf(id, CartographyLimits.ID_LENGTH));
            buffer.writeVarInt(delta.changes().size());
            for (var change : delta.changes()) {
                var page = change.page();
                MapPageHeader.write(buffer, page);
                buffer.writeVarInt(change.prefix()); buffer.writeVarInt(change.removed());
                buffer.writeBoolean(change.pixelsChanged());
                if (change.pixelsChanged()) PixelCodec.writeLayer(buffer, page.drawing().pixels());
                buffer.writeVarInt(page.drawing().elements().size());
                for (var element : page.drawing().elements()) {
                    MapElementCodec.write(buffer, element);
                    if (buffer.readableBytes() > CartographyLimits.ACTION_BYTES) return null;
                }
                buffer.writeBoolean(change.hotspotsChanged());
                if (change.hotspotsChanged()) {
                    buffer.writeVarInt(page.hotspots().size()); page.hotspots().forEach(hotspot -> MapHotspotCodec.write(buffer, hotspot));
                }
                buffer.writeBoolean(change.regionsChanged());
                if (change.regionsChanged()) MapWorldRegionCodec.write(buffer, page.worldRegions());
                if (buffer.readableBytes() > CartographyLimits.ACTION_BYTES) return null;
            }
            byte[] bytes = new byte[buffer.readableBytes()]; buffer.readBytes(bytes); return bytes;
        } finally { buffer.release(); }
    }

    public static CartographyDelta decode(byte[] bytes) {
        if (bytes.length > CartographyLimits.ACTION_BYTES) throw CartographyValidator.invalid("size");
        var buffer = new FriendlyByteBuf(Unpooled.wrappedBuffer(bytes));
        try {
            var header = CartographyWireHeader.read(buffer);
            int pageCount = MapElementCodec.count(buffer, CartographyLimits.PAGES);
            var ids = new ArrayList<String>(pageCount);
            for (int i = 0; i < pageCount; i++) ids.add(buffer.readUtf(CartographyLimits.ID_LENGTH));
            int count = MapElementCodec.count(buffer, CartographyLimits.PAGES);
            var changes = new ArrayList<CartographyDelta.PageChange>(count);
            for (int i = 0; i < count; i++) {
                var pageHeader = MapPageHeader.read(buffer);
                int prefix = MapElementCodec.count(buffer, CartographyLimits.ELEMENTS), removed = MapElementCodec.count(buffer, CartographyLimits.ELEMENTS);
                boolean pixelsChanged = buffer.readBoolean();
                PixelLayer pixels = pixelsChanged ? PixelCodec.readLayer(buffer) : PixelLayer.empty();
                var drawing = MapElementCodec.readElements(buffer);
                boolean hotspotsChanged = buffer.readBoolean();
                int hotspots = hotspotsChanged ? MapElementCodec.count(buffer, CartographyLimits.HOTSPOTS) : 0;
                var links = new ArrayList<MapHotspot>(hotspots);
                for (int j = 0; j < hotspots; j++) links.add(MapHotspotCodec.read(buffer));
                boolean regionsChanged = buffer.readBoolean();
                var regions = regionsChanged ? MapWorldRegionCodec.read(buffer) : java.util.List.<MapWorldRegion>of();
                changes.add(new CartographyDelta.PageChange(new MapPage(pageHeader.id(), pageHeader.name(), pageHeader.width(), pageHeader.height(), pageHeader.projection(),
                    new MapDrawing(pixels, drawing), links, regions), prefix, removed, hotspotsChanged, regionsChanged, pixelsChanged));
            }
            if (buffer.isReadable()) throw new IllegalArgumentException("Trailing cartography delta bytes");
            return new CartographyDelta(header.basePageId(), header.automaticPageSelection(), header.fallback(), ids, changes, header.palette());
        } finally { buffer.release(); }
    }
}
