package net.methanium.veiled.network.boundary;

import java.util.ArrayList;
import net.methanium.veiled.map.cartography.model.MapPoint;
import net.methanium.veiled.map.model.geometry.CircularPlayArea;
import net.methanium.veiled.map.model.geometry.PlayArea;
import net.methanium.veiled.map.model.geometry.PolygonArea;
import net.methanium.veiled.map.model.geometry.RectangleArea;
import net.methanium.veiled.position.boundary.BoundaryLimits;
import net.minecraft.network.FriendlyByteBuf;

// Explicit shape tags; never enum ordinals.
public final class BoundaryShapeCodecs {
    private static final int CIRCLE = 0;
    private static final int RECTANGLE = 1;
    private static final int ORTHOGONAL_POLYGON = 2;

    private BoundaryShapeCodecs() {}

    public static void write(FriendlyByteBuf out, PlayArea area, boolean legacy) {
        switch (area) {
            case CircularPlayArea circle -> {
                out.writeByte(CIRCLE);
                out.writeDouble(circle.centerX());
                out.writeDouble(circle.centerZ());
                out.writeDouble(circle.radius());
            }
            case RectangleArea rectangle -> {
                out.writeByte(RECTANGLE);
                out.writeDouble(rectangle.minX());
                out.writeDouble(rectangle.minZ());
                out.writeDouble(rectangle.maxX());
                out.writeDouble(rectangle.maxZ());
            }
            case PolygonArea polygon -> {
                out.writeByte(ORTHOGONAL_POLYGON);
                int count = polygon.vertices().size();
                if (legacy) requireVertexCount(count);
                out.writeVarInt(count);
                for (MapPoint point : polygon.vertices()) {
                    out.writeDouble(point.x());
                    out.writeDouble(point.y()); // MapPoint.y is world Z here.
                }
            }
        }
    }

    public static PlayArea read(FriendlyByteBuf in, boolean legacy) {
        return switch (in.readUnsignedByte()) {
            case CIRCLE -> new CircularPlayArea(finite(in), finite(in), finite(in));
            case RECTANGLE -> new RectangleArea(finite(in), finite(in), finite(in), finite(in));
            case ORTHOGONAL_POLYGON -> {
                int count = in.readVarInt();
                if (legacy) requireVertexCount(count);
                else if (count < 4 || count > in.readableBytes() / (2 * Double.BYTES))
                    throw new IllegalArgumentException("Invalid boundary vertex count");
                var points = new ArrayList<MapPoint>(count);
                for (int index = 0; index < count; index++) points.add(new MapPoint(finite(in), finite(in)));
                // The constructor rejects non-simple and non-orthogonal polygons.
                yield new PolygonArea(points);
            }
            default -> throw new IllegalArgumentException("Unknown boundary shape");
        };
    }

    static double finite(FriendlyByteBuf in) {
        double value = in.readDouble();
        if (!Double.isFinite(value)) throw new IllegalArgumentException("Non-finite boundary coordinate");
        return value;
    }

    private static void requireVertexCount(int count) {
        // A closed simple orthogonal polygon needs at least four vertices.
        if (count < 4 || count > BoundaryLimits.MAX_POLYGON_VERTICES)
            throw new IllegalArgumentException("Invalid boundary vertex count");
    }
}
