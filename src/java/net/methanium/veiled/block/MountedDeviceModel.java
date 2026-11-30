package net.methanium.veiled.block;

import com.google.gson.JsonArray;
import com.google.gson.JsonParser;
import com.mojang.math.Axis;
import com.mojang.math.Transformation;
import java.io.IOException;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.EnumMap;
import java.util.List;
import java.util.Map;
import net.minecraft.core.Direction;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.Vec3;
import net.minecraft.world.phys.shapes.Shapes;
import net.minecraft.world.phys.shapes.VoxelShape;
import org.joml.Vector3f;

final class MountedDeviceModel {
    private static final Map<Direction, Geometry> BUG = geometry(readElements("bug"), false);
    private static final Map<Direction, Geometry> WEDGE = geometry(readElements("door_wedge"), true);

    record Geometry(List<AABB> boxes, AABB bounds, VoxelShape blockShape, Transformation transformation) {}

    private MountedDeviceModel() {}

    static Geometry forFace(Direction face) {
        return BUG.get(face);
    }

    static Geometry wedge(Direction face) {
        return WEDGE.get(face);
    }

    private static List<AABB> readElements(String name) {
        try (var stream = MountedDeviceModel.class.getResourceAsStream("/assets/veiled/models/block/" + name + ".json")) {
            if (stream == null) throw new IllegalStateException("Missing mounted device model " + name);
            var model = JsonParser.parseReader(new InputStreamReader(stream, StandardCharsets.UTF_8)).getAsJsonObject();
            var elements = model.getAsJsonArray("elements");
            if (elements == null || elements.isEmpty())
                throw new IllegalStateException("Mounted device model must declare its box elements");

            var boxes = new ArrayList<AABB>(elements.size());
            for (var value : elements) {
                var element = value.getAsJsonObject();
                if (element.has("rotation"))
                    throw new IllegalStateException("Mounted device model elements must be axis-aligned");

                var start = coordinates(element.getAsJsonArray("from"));
                var end = coordinates(element.getAsJsonArray("to"));
                if (!(start.x < end.x && start.y < end.y && start.z < end.z))
                    throw new IllegalStateException("Mounted device model has an empty box element");
                boxes.add(new AABB(start, end));
            }
            return boxes;
        } catch (IOException failure) {
            throw new IllegalStateException("Could not read mounted device model", failure);
        }
    }

    private static Vec3 coordinates(JsonArray corner) {
        if (corner == null || corner.size() != 3)
            throw new IllegalStateException("Mounted device model corners must have three coordinates");
        double x = corner.get(0).getAsDouble();
        double y = corner.get(1).getAsDouble();
        double z = corner.get(2).getAsDouble();
        if (!Double.isFinite(x) || !Double.isFinite(y) || !Double.isFinite(z))
            throw new IllegalStateException("Mounted device model has a non-finite corner");
        return new Vec3(x / 16 - 0.5, y / 16, z / 16 - 0.5);
    }

    private static Map<Direction, Geometry> geometry(List<AABB> elements, boolean onFloor) {
        var faces = new EnumMap<Direction, Geometry>(Direction.class);
        for (var face : Direction.values()) {
            if (onFloor && !face.getAxis().isHorizontal()) continue;
            var rotation = onFloor ? Axis.YP.rotationDegrees(-face.toYRot()) : face.getRotation();
            var x = axis(rotation.transform(new Vector3f(1, 0, 0)));
            var y = axis(rotation.transform(new Vector3f(0, 1, 0)));
            var z = axis(rotation.transform(new Vector3f(0, 0, 1)));
            var translation = x.add(z).scale(-0.5);
            var transform = new Transformation(translation.toVector3f(), rotation, null, null);
            var anchor = new Vec3(0.5 - y.x * 0.5, 0.5 - y.y * 0.5, 0.5 - y.z * 0.5);

            VoxelShape blockShape = Shapes.empty();
            var boxes = new ArrayList<AABB>(elements.size());
            for (var element : elements) {
                var from = x.scale(element.minX).add(y.scale(element.minY)).add(z.scale(element.minZ));
                var to = x.scale(element.maxX).add(y.scale(element.maxY)).add(z.scale(element.maxZ));
                var box = new AABB(from, to);
                boxes.add(box);
                blockShape = Shapes.or(blockShape, Shapes.create(box.move(anchor)));
            }
            var bounds = boxes.stream().reduce(AABB::minmax).orElseThrow();
            faces.put(face, new Geometry(List.copyOf(boxes), bounds, blockShape, transform));
        }
        return Map.copyOf(faces);
    }

    private static Vec3 axis(Vector3f vector) {
        return new Vec3(Math.round(vector.x), Math.round(vector.y), Math.round(vector.z));
    }
}
