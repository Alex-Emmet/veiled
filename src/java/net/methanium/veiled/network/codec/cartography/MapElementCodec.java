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


import net.minecraft.network.FriendlyByteBuf;

public final class MapElementCodec {
    private MapElementCodec() {}

    public static int count(FriendlyByteBuf buffer, int max) {
        int count = buffer.readVarInt();
        if (count < 0 || count > max) throw new IllegalArgumentException("Invalid cartography count");
        return count;
    }

    static java.util.List<MapElement> readElements(FriendlyByteBuf buffer) {
        int count = count(buffer, CartographyLimits.ELEMENTS);
        var elements = new java.util.ArrayList<MapElement>(count);
        for (int i = 0; i < count; i++) elements.add(read(buffer));
        return elements;
    }

    public static void point(FriendlyByteBuf buffer, MapPoint point) {
        if (!CartographyValidator.validPoint(point)) throw CartographyValidator.invalid("element");
        buffer.writeDouble(point.x()); buffer.writeDouble(point.y());
    }

    public static MapPoint point(FriendlyByteBuf buffer) {
        MapPoint point = new MapPoint(buffer.readDouble(), buffer.readDouble());
        if (!CartographyValidator.validPoint(point)) throw CartographyValidator.invalid("element");
        return point;
    }

    public static void write(FriendlyByteBuf buffer, MapElement element) {
        CartographyValidator.requireValidElement(element);
        buffer.writeUtf(element.id(), CartographyLimits.ID_LENGTH);
        switch (element) {
            case MapElement.Label value -> {
                buffer.writeByte(2); buffer.writeInt(value.color()); point(buffer, value.position());
                buffer.writeUtf(value.text(), CartographyLimits.LABEL_LENGTH);
                buffer.writeUtf(value.style().category(), CartographyLimits.NAME_LENGTH);
                buffer.writeDouble(value.style().minimumZoom()); buffer.writeDouble(value.style().maximumZoom()); buffer.writeInt(value.style().priority());
            }
        }
    }

    public static MapElement read(FriendlyByteBuf buffer) {
        String id = buffer.readUtf(CartographyLimits.ID_LENGTH);
        int type = buffer.readUnsignedByte();
        int color = buffer.readInt();
        MapElement element = switch (type) {
            case 2 -> new MapElement.Label(id, point(buffer), buffer.readUtf(CartographyLimits.LABEL_LENGTH), color,
                new MapLabelStyle(buffer.readUtf(CartographyLimits.NAME_LENGTH), buffer.readDouble(), buffer.readDouble(), buffer.readInt()));
            default -> throw new IllegalArgumentException("Unknown drawing element");
        };
        CartographyValidator.requireValidElement(element);
        return element;
    }
}
