package net.methanium.veiled.network.codec.cartography;

import java.util.LinkedHashMap;
import java.util.Map;
import net.methanium.veiled.map.cartography.validation.CartographyLimits;
import net.minecraft.network.FriendlyByteBuf;

public final class MapPaletteCodec {
    private MapPaletteCodec() {}
    public static void write(FriendlyByteBuf buffer, Map<String, Integer> palette) {
        if (palette.size() > 64) throw new IllegalArgumentException("Palette exceeds 64 colors");
        buffer.writeVarInt(palette.size());
        palette.entrySet().stream().sorted(Map.Entry.comparingByKey()).forEach(entry -> { buffer.writeUtf(entry.getKey(), CartographyLimits.NAME_LENGTH); buffer.writeInt(entry.getValue()); });
    }
    public static Map<String, Integer> read(FriendlyByteBuf buffer) {
        int size = MapElementCodec.count(buffer, 64); var palette = new LinkedHashMap<String, Integer>();
        for (int i = 0; i < size; i++) if (palette.put(buffer.readUtf(CartographyLimits.NAME_LENGTH), buffer.readInt()) != null) throw new IllegalArgumentException("Duplicate palette color");
        return Map.copyOf(palette);
    }
}
