package net.methanium.veiled.network.codec.cartography;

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


import java.util.*;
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
