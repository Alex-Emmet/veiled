package net.methanium.veiled.network.codec.cartography;

import net.methanium.veiled.map.cartography.model.*;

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


import net.methanium.veiled.map.model.geometry.CircularPlayArea;
import net.methanium.veiled.map.model.geometry.PlayArea;
import net.methanium.veiled.map.model.geometry.PolygonArea;
import net.methanium.veiled.map.model.geometry.RectangleArea;

import java.util.ArrayList;
import net.methanium.veiled.map.cartography.model.MapPoint;
import net.minecraft.network.RegistryFriendlyByteBuf;

public final class PlayAreaCodec {
    private PlayAreaCodec() {}
    public static void write(RegistryFriendlyByteBuf buffer, PlayArea area) {
        switch (area) {
            case CircularPlayArea circle -> { buffer.writeByte(0); buffer.writeDouble(circle.centerX()); buffer.writeDouble(circle.centerZ()); buffer.writeDouble(circle.radius()); }
            case RectangleArea rectangle -> { buffer.writeByte(1); buffer.writeDouble(rectangle.minX()); buffer.writeDouble(rectangle.minZ()); buffer.writeDouble(rectangle.maxX()); buffer.writeDouble(rectangle.maxZ()); }
            case PolygonArea polygon -> {
                buffer.writeByte(2); buffer.writeVarInt(polygon.vertices().size());
                for (var point : polygon.vertices()) { buffer.writeDouble(point.x()); buffer.writeDouble(point.y()); }
            }
        }
    }
    public static PlayArea read(RegistryFriendlyByteBuf buffer) {
        return switch (buffer.readUnsignedByte()) {
            case 0 -> new CircularPlayArea(buffer.readDouble(), buffer.readDouble(), buffer.readDouble());
            case 1 -> new RectangleArea(buffer.readDouble(), buffer.readDouble(), buffer.readDouble(), buffer.readDouble());
            case 2 -> {
                int count = buffer.readVarInt();
                if (count < 4 || count > buffer.readableBytes() / (2 * Double.BYTES))
                    throw new IllegalArgumentException("Invalid vertex count");
                var vertices = new ArrayList<MapPoint>(count);
                for (int i = 0; i < count; i++) vertices.add(new MapPoint(buffer.readDouble(), buffer.readDouble()));
                yield new PolygonArea(vertices);
            }
            default -> throw new IllegalArgumentException("Unknown area shape");
        };
    }
}
