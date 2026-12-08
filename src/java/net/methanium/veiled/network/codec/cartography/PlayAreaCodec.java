package net.methanium.veiled.network.codec.cartography;

import java.util.ArrayList;
import net.methanium.veiled.map.cartography.model.MapPoint;
import net.methanium.veiled.map.model.geometry.CircularPlayArea;
import net.methanium.veiled.map.model.geometry.PlayArea;
import net.methanium.veiled.map.model.geometry.PolygonArea;
import net.methanium.veiled.map.model.geometry.RectangleArea;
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
