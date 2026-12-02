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
