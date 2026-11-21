package net.methanium.veiled.infrastructure.acoustic.geometry;

import net.methanium.veiled.spatial.geometry.AcousticRoomId;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.Vec3;

public record PublishedRoomCollision(PublishedAcousticGeometry geometry, NightRoomIndex rooms, AcousticRoomId room) {
    private static final int MAX_QUERY_CELLS = 4096;
    private static final double CONTACT_SKIN = 1e-7;

    public PublishedRoomCollision(AcousticTopology topology, AcousticRoomId room) {
        this(topology.publishedGeometry(), topology.nightRooms(), room);
    }

    public Vec3 clip(AABB body, Vec3 movement) {
        if (!contains(body)) return movement;
        double contact = firstContact(body, movement);
        return contact == 1 ? movement : movement.scale(Math.max(0, contact - CONTACT_SKIN / movement.length()));
    }

    public boolean accepts(AABB body, Vec3 movement) {
        return !contains(body) || firstContact(body, movement) == 1;
    }

    public boolean contains(AABB body) {
        return firstContact(body, Vec3.ZERO) == 1;
    }

    // Query the published grid directly. Its face masks include walls inside a connected room.
    private double firstContact(AABB body, Vec3 movement) {
        var swept = body.expandTowards(movement);
        var min = BlockPos.containing(swept.minX, swept.minY, swept.minZ);
        var max = BlockPos.containing(Math.nextDown(swept.maxX), Math.nextDown(swept.maxY), Math.nextDown(swept.maxZ));
        long width = (long) max.getX() - min.getX() + 1;
        long height = (long) max.getY() - min.getY() + 1;
        long depth = (long) max.getZ() - min.getZ() + 1;
        if (width > MAX_QUERY_CELLS || height > MAX_QUERY_CELLS || depth > MAX_QUERY_CELLS
                || width * height * depth > MAX_QUERY_CELLS) return 0;
        double first = 1;
        var grid = geometry.grid();
        for (var cell : BlockPos.betweenClosed(min, max)) {
            int x = cell.getX(), y = cell.getY(), z = cell.getZ();
            int index = grid.index(cell);
            if (rooms.roomAtIndex(index) != room.value()) {
                first = Math.min(first, contact(body, movement, x, y, z, x + 1, y + 1, z + 1));
                continue;
            }
            if (x < max.getX() && !geometry.canCross(index, grid.index(cell.east()), Direction.EAST))
                first = Math.min(first, contact(body, movement, x + 1, y, z, x + 1, y + 1, z + 1));
            if (y < max.getY() && !geometry.canCross(index, grid.index(cell.above()), Direction.UP))
                first = Math.min(first, contact(body, movement, x, y + 1, z, x + 1, y + 1, z + 1));
            if (z < max.getZ() && !geometry.canCross(index, grid.index(cell.south()), Direction.SOUTH))
                first = Math.min(first, contact(body, movement, x, y, z + 1, x + 1, y + 1, z + 1));
        }
        return first;
    }

    private static double contact(AABB body, Vec3 movement, double x1, double y1, double z1,
            double x2, double y2, double z2) {
        double enter = Math.max(entry(body.minX, body.maxX, movement.x, x1, x2),
            Math.max(entry(body.minY, body.maxY, movement.y, y1, y2), entry(body.minZ, body.maxZ, movement.z, z1, z2)));
        double exit = Math.max(entry(body.minX, body.maxX, -movement.x, x1, x2),
            Math.max(entry(body.minY, body.maxY, -movement.y, y1, y2), entry(body.minZ, body.maxZ, -movement.z, z1, z2)));
        double start = Math.max(0, enter);
        return start < Math.min(1, -exit) ? start : 1;
    }

    private static double entry(double min, double max, double delta, double near, double far) {
        if (delta > 0) return (near - max) / delta;
        if (delta < 0) return (far - min) / delta;
        return max > near && min < far ? Double.NEGATIVE_INFINITY : Double.POSITIVE_INFINITY;
    }
}
