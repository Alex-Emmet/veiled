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


import java.util.ArrayList;
import java.util.List;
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
