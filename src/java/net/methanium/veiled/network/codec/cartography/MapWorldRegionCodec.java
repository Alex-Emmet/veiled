package net.methanium.veiled.network.codec.cartography;

import java.util.ArrayList;
import java.util.List;
import net.methanium.veiled.map.cartography.model.MapPoint;
import net.methanium.veiled.map.cartography.model.MapWorldRegion;
import net.methanium.veiled.map.cartography.validation.CartographyLimits;
import net.methanium.veiled.map.cartography.validation.CartographyValidator;
import net.minecraft.network.FriendlyByteBuf;

public final class MapWorldRegionCodec {
    private MapWorldRegionCodec() {}
    public static void write(FriendlyByteBuf buffer, List<MapWorldRegion> values) {
        if (values.size() > CartographyLimits.WORLD_REGIONS) throw CartographyValidator.invalid("regions");
        buffer.writeVarInt(values.size());
        for (var value : values) writeRegion(buffer, value);
    }

    public static void writeRegion(FriendlyByteBuf buffer, MapWorldRegion value) {
        if (!CartographyValidator.validRegion(value)) throw CartographyValidator.invalid("region");
        buffer.writeUtf(value.id(), CartographyLimits.ID_LENGTH);
        buffer.writeUtf(value.name(), CartographyLimits.NAME_LENGTH);
        buffer.writeInt(value.minX()); buffer.writeInt(value.minY()); buffer.writeInt(value.minZ());
        buffer.writeInt(value.maxX()); buffer.writeInt(value.maxY()); buffer.writeInt(value.maxZ()); buffer.writeInt(value.priority());
        buffer.writeVarInt(value.footprint().size());
        for (var point : value.footprint()) { buffer.writeDouble(point.x()); buffer.writeDouble(point.y()); }
    }

    public static List<MapWorldRegion> read(FriendlyByteBuf buffer) {
        int count = MapElementCodec.count(buffer, CartographyLimits.WORLD_REGIONS);
        var values = new ArrayList<MapWorldRegion>(count);
        for (int i = 0; i < count; i++) values.add(readRegion(buffer));
        return List.copyOf(values);
    }

    public static MapWorldRegion readRegion(FriendlyByteBuf buffer) {
        String id = buffer.readUtf(CartographyLimits.ID_LENGTH), name = buffer.readUtf(CartographyLimits.NAME_LENGTH);
        int minX = buffer.readInt(), minY = buffer.readInt(), minZ = buffer.readInt(), maxX = buffer.readInt(), maxY = buffer.readInt(), maxZ = buffer.readInt(), priority = buffer.readInt();
        int vertices = MapElementCodec.count(buffer, CartographyLimits.POLYGON_VERTICES);
        var footprint = new ArrayList<MapPoint>(vertices);
        for (int j = 0; j < vertices; j++) footprint.add(new MapPoint(buffer.readDouble(), buffer.readDouble()));
        var value = new MapWorldRegion(id, name, minX, minY, minZ, maxX, maxY, maxZ, priority, footprint);
        if (!CartographyValidator.validRegion(value)) throw CartographyValidator.invalid("region");
        return value;
    }
}
