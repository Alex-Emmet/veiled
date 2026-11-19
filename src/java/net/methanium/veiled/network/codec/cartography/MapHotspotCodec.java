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
