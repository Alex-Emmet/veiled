package net.methanium.veiled.network;

import java.util.ArrayList;
import net.methanium.veiled.map.cartography.*;
import net.minecraft.network.FriendlyByteBuf;

public final class MapHotspotCodec {
    private MapHotspotCodec() {}
    public static void write(FriendlyByteBuf buffer, MapHotspot value) {
        if (!CartographyValidator.validHotspot(value)) throw CartographyValidator.invalid("polygon");
        buffer.writeUtf(value.id(), CartographyLimits.ID_LENGTH);
        buffer.writeUtf(value.label(), CartographyLimits.NAME_LENGTH);
        buffer.writeInt(value.priority()); buffer.writeVarInt(value.polygon().size());
        value.polygon().forEach(point -> MapElementCodec.point(buffer, point));
        switch (value.action()) {
            case MapHotspotAction.OpenPage action -> {
                buffer.writeByte(0); buffer.writeUtf(action.pageId(), CartographyLimits.ID_LENGTH);
                MapElementCodec.point(buffer, action.focus());
            }
        }
    }

    public static MapHotspot read(FriendlyByteBuf buffer) {
        String id = buffer.readUtf(CartographyLimits.ID_LENGTH), label = buffer.readUtf(CartographyLimits.NAME_LENGTH);
        int priority = buffer.readInt(), count = MapElementCodec.count(buffer, CartographyLimits.POLYGON_VERTICES);
        var points = new ArrayList<MapPoint>(count);
        for (int i = 0; i < count; i++) points.add(MapElementCodec.point(buffer));
        if (buffer.readUnsignedByte() != 0) throw new IllegalArgumentException("Unknown hotspot action");
        var value = new MapHotspot(id, label, points, priority, new MapHotspotAction.OpenPage(
            buffer.readUtf(CartographyLimits.ID_LENGTH), MapElementCodec.point(buffer)));
        if (!CartographyValidator.validHotspot(value)) throw CartographyValidator.invalid("polygon");
        return value;
    }
}
