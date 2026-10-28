package net.methanium.veiled.network;

import java.util.ArrayList;
import java.util.List;
import net.methanium.veiled.map.cartography.*;
import net.minecraft.network.FriendlyByteBuf;

public final class MapWorldRegionCodec {
    private MapWorldRegionCodec() {}
    public static void write(FriendlyByteBuf buffer, List<MapWorldRegion> values) {
        if (values.size() > CartographyLimits.WORLD_REGIONS) throw CartographyValidator.invalid("regions");
        buffer.writeVarInt(values.size());
        for (var value : values) {
            if (!CartographyValidator.validRegion(value)) throw CartographyValidator.invalid("region");
            buffer.writeUtf(value.id(), CartographyLimits.ID_LENGTH);
            buffer.writeUtf(value.name(), CartographyLimits.NAME_LENGTH);
            buffer.writeInt(value.minX()); buffer.writeInt(value.minY()); buffer.writeInt(value.minZ());
            buffer.writeInt(value.maxX()); buffer.writeInt(value.maxY()); buffer.writeInt(value.maxZ()); buffer.writeInt(value.priority());
        }
    }
    public static List<MapWorldRegion> read(FriendlyByteBuf buffer) {
        int count = MapElementCodec.count(buffer, CartographyLimits.WORLD_REGIONS);
        var values = new ArrayList<MapWorldRegion>(count);
        for (int i = 0; i < count; i++) {
            var value = new MapWorldRegion(buffer.readUtf(CartographyLimits.ID_LENGTH), buffer.readUtf(CartographyLimits.NAME_LENGTH), buffer.readInt(), buffer.readInt(),
                buffer.readInt(), buffer.readInt(), buffer.readInt(), buffer.readInt(), buffer.readInt());
            if (!CartographyValidator.validRegion(value)) throw CartographyValidator.invalid("region");
            values.add(value);
        }
        return List.copyOf(values);
    }
}
