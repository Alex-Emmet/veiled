package net.methanium.veiled.network.codec.cartography;

import net.methanium.veiled.map.cartography.model.*;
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


import java.util.Map;
import net.methanium.veiled.map.cartography.model.CartographyDefinition;
import net.methanium.veiled.map.cartography.model.MapPage;
import java.util.function.Consumer;
import net.methanium.veiled.map.cartography.validation.CartographyLimits;
import net.minecraft.network.FriendlyByteBuf;

record CartographyWireHeader(String basePageId, boolean automaticPageSelection,
        CartographyDefinition.PageFallback fallback, Map<String, Integer> palette) {
    static CartographyWireHeader read(FriendlyByteBuf buffer) {
        String base = buffer.readUtf(CartographyLimits.ID_LENGTH);
        boolean automatic = buffer.readBoolean();
        var fallback = buffer.readEnum(CartographyDefinition.PageFallback.class);
        return new CartographyWireHeader(base, automatic, fallback, MapPaletteCodec.read(buffer));
    }

    static void writePages(FriendlyByteBuf out, CartographyDefinition book, Consumer<MapPage> writeIndex) {
        CartographyWireHeader.write(out, book.basePageId(), book.automaticPageSelection(), book.fallback(), book.palette());
        out.writeVarInt(book.pages().size());
        for (var page : book.pages()) {
            MapPageHeader.write(out, page);
            writeIndex.accept(page);
        }
    }

    static void write(FriendlyByteBuf buffer, String base, boolean automatic,
            CartographyDefinition.PageFallback fallback, Map<String, Integer> palette) {
        buffer.writeUtf(base, CartographyLimits.ID_LENGTH);
        buffer.writeBoolean(automatic);
        buffer.writeEnum(fallback);
        MapPaletteCodec.write(buffer, palette);
    }
}
