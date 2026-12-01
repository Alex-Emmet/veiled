package net.methanium.veiled.network.codec.cartography;

import net.minecraft.network.FriendlyByteBuf;
import net.methanium.veiled.map.cartography.validation.CartographyLimits;
import net.methanium.veiled.map.cartography.model.MapPage;
import net.methanium.veiled.map.cartography.model.MapProjection;

record MapPageHeader(String id, String name, int width, int height, MapProjection projection) {
    static void write(FriendlyByteBuf buffer, MapPage page) {
        buffer.writeUtf(page.id(), CartographyLimits.ID_LENGTH);
        buffer.writeUtf(page.displayName(), CartographyLimits.NAME_LENGTH);
        buffer.writeVarInt(page.width());
        buffer.writeVarInt(page.height());
        MapProjectionCodec.write(buffer, page.projection());
    }

    static MapPageHeader read(FriendlyByteBuf buffer) {
        return read(buffer, CartographyLimits.PAGE_DIMENSION);
    }

    static MapPageHeader read(FriendlyByteBuf buffer, int maxDimension) {
        String id = buffer.readUtf(CartographyLimits.ID_LENGTH);
        String name = buffer.readUtf(CartographyLimits.NAME_LENGTH);
        int width = MapElementCodec.count(buffer, maxDimension);
        int height = MapElementCodec.count(buffer, maxDimension);
        return new MapPageHeader(id, name, width, height, MapProjectionCodec.read(buffer));
    }
}
