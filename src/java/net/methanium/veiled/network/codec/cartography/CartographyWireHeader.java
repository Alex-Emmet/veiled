package net.methanium.veiled.network.codec.cartography;

import java.util.Map;
import java.util.function.Consumer;
import net.methanium.veiled.map.cartography.model.CartographyDefinition;
import net.methanium.veiled.map.cartography.model.MapPage;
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
