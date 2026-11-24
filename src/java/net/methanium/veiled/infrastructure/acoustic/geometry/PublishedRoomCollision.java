package net.methanium.veiled.infrastructure.acoustic.geometry;

import net.methanium.veiled.spatial.geometry.AcousticRoomId;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.Vec3;

public record PublishedRoomCollision(AcousticGeometryView geometry, AcousticRoomId room) {
    private static final int MAX_QUERY_CELLS = 4096;
    private static final double CONTACT_SKIN = 1e-7;

    private static final Direction[] FORWARD_FACES = {Direction.EAST, Direction.UP, Direction.SOUTH};
    private static final Contact PENDING = new Contact(0, true);

    private record Contact(double fraction, boolean pending) {
        boolean complete() { return !pending && fraction == 1; }
    }

    public Vec3 clip(AABB body, Vec3 movement) {
        var start = firstContact(body, Vec3.ZERO);
        if (start.pending()) return Vec3.ZERO;
        if (!start.complete()) return movement;

        var hit = firstContact(body, movement);
        if (hit.pending()) return Vec3.ZERO;
        if (hit.complete()) return movement;
        return movement.scale(Math.max(0, hit.fraction() - CONTACT_SKIN / movement.length()));
    }

    public boolean accepts(AABB body, Vec3 movement) {
        var start = firstContact(body, Vec3.ZERO);
        return !start.pending() && (!start.complete() || firstContact(body, movement).complete());
    }

    public boolean contains(AABB body) {
        return firstContact(body, Vec3.ZERO).complete();
    }

    // Query published faces as well as room IDs to retain walls inside connected rooms.
    private Contact firstContact(AABB body, Vec3 movement) {
        var swept = body.expandTowards(movement);
        var min = BlockPos.containing(swept.minX, swept.minY, swept.minZ);
        var max = BlockPos.containing(Math.nextDown(swept.maxX), Math.nextDown(swept.maxY), Math.nextDown(swept.maxZ));
        long width = (long) max.getX() - min.getX() + 1;
        long height = (long) max.getY() - min.getY() + 1;
        long depth = (long) max.getZ() - min.getZ() + 1;
        if (width > MAX_QUERY_CELLS || height > MAX_QUERY_CELLS || depth > MAX_QUERY_CELLS
                || width * height * depth > MAX_QUERY_CELLS) return new Contact(0, false);
        double first = 1;
        for (var cell : BlockPos.betweenClosed(min, max)) {
            int x = cell.getX(), y = cell.getY(), z = cell.getZ();
            if (!(geometry.lookupRoom(cell) instanceof AcousticGeometryView.KnownRoom membership)) return PENDING;
            if (!room.equals(membership.room())) {
                first = Math.min(first, contact(body, movement, x, y, z, x + 1, y + 1, z + 1));
                continue;
            }
            for (var direction : FORWARD_FACES) {
                var next = cell.relative(direction);
                if (next.getX() > max.getX() || next.getY() > max.getY() || next.getZ() > max.getZ()) continue;
                switch (geometry.publishedCrossing(cell, next, direction)) {
                    case PENDING -> { return PENDING; }
                    case CLOSED -> first = Math.min(first, contact(body, movement, next.getX(), next.getY(), next.getZ(),
                        x + 1, y + 1, z + 1));
                    case OPEN -> {}
                }
            }
        }
        return new Contact(first, false);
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
