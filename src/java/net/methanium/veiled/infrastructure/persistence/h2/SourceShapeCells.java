package net.methanium.veiled.infrastructure.persistence.h2;

import static net.methanium.veiled.map.persistence.PathSourceRepository.*;

import java.sql.Connection;
import java.sql.SQLException;
import java.util.ArrayList;
import java.util.TreeSet;
import java.util.UUID;
import net.methanium.veiled.map.persistence.AuthoredNavigation.*;
import net.methanium.veiled.map.persistence.PathLinkCell;

final class SourceShapeCells {
    private static final long BYTES_PER_CANDIDATE = 2_048;
    private static final int WORK_PER_CANDIDATE = SourceLinkCells.LEVELS + 2;

    record Bounds(Cell min, Cell max) {}
    private record Span(UUID owner, UUID before, UUID after, Position from, Position to) {}

    private SourceShapeCells() {}

    static Bounds bounds(Section section) {
        var bounds = section.bounds();
        return bounds(bounds.min(), bounds.max());
    }

    static Bounds bounds(Position from, Position to) {
        var min = Cell.containing(from.x(), from.y(), from.z());
        var max = Cell.containing(to.x(), to.y(), to.z());
        return new Bounds(new Cell(SourceLinkCells.lower(min.x(), min.x(), from.x()),
            SourceLinkCells.lower(min.y(), min.y(), from.y()), SourceLinkCells.lower(min.z(), min.z(), from.z())), max);
    }

    static void close(Connection connection, UUID map, UUID owner, long ordinal) throws SQLException {
        Jdbc.update(connection, """
            DELETE FROM source_shape_cell_current WHERE map_id = ? AND span_order IN (
                SELECT span_order FROM source_shape_span WHERE map_id = ? AND owner_id = ? AND end_ordinal IS NULL
            )
            """, map, map, owner);
        Jdbc.update(connection, """
            UPDATE source_shape_span SET end_ordinal = ? WHERE map_id = ? AND owner_id = ? AND end_ordinal IS NULL
            """, ordinal, map, owner);
    }

    static void insert(Connection connection, UUID map, long ordinal, Section section) throws SQLException {
        insert(connection, map, ordinal, Kind.CORRIDOR, section.corridor().id(), section.from().id(), section.to().id(),
            section.from().position(), section.to().position(), bounds(section));
    }

    static void insert(Connection connection, UUID map, long ordinal, EntryRegion entry) throws SQLException {
        insert(connection, map, ordinal, Kind.ENTRY_REGION, entry.id(), null, null, entry.min(), entry.max(),
            bounds(entry.min(), entry.max()));
    }

    private static void insert(Connection connection, UUID map, long ordinal, Kind kind, UUID owner, UUID before, UUID after,
            Position from, Position to, Bounds bounds) throws SQLException {
        var last = Jdbc.one(connection, """
            SELECT span_order FROM source_shape_span WHERE map_id = ? ORDER BY span_order DESC FETCH FIRST ROW ONLY
            """, row -> row.getLong(1), map);
        long order = last == null ? 0 : Math.incrementExact(last);
        Jdbc.update(connection, """
            INSERT INTO source_shape_span
                (map_id, span_order, kind, owner_id, first_ordinal, before_id, after_id, ax, ay, az, bx, by, bz)
            VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?)
            """, map, order, kind.name(), owner, ordinal, before, after, from.x(), from.y(), from.z(), to.x(), to.y(), to.z());

        SourceLinkCells.visitTiles(bounds.min(), bounds.max(), (level, x, y, z) -> {
            Jdbc.update(connection, "INSERT INTO source_shape_cell_current VALUES (?, ?, ?, ?, ?, ?, ?)",
                map, kind.name(), level, x, y, z, order);
            Jdbc.update(connection, "INSERT INTO source_shape_cell_history VALUES (?, ?, ?, ?, ?, ?, ?)",
                map, kind.name(), level, x, y, z, order);
        });
    }

    static <T> Page<T> page(Connection connection, Revision revision, boolean historical, Cell cell, Kind kind, long after,
            Allowance allowance, Class<T> type) throws SQLException {
        int levels = SourceLinkCells.LEVELS;
        int limit = (int) Math.min(Math.min(allowance.rows(), (allowance.work() - levels) / WORK_PER_CANDIDATE),
            allowance.decodedBytes() / BYTES_PER_CANDIDATE);
        if (after < -1 || limit <= 0) throw new IllegalArgumentException("Invalid authored coverage cursor or allowance");

        var candidates = new TreeSet<Long>();
        String table = historical ? "source_shape_cell_history" : "source_shape_cell_current";
        for (int level = 0; level < levels; level++) {
            var tile = SourceLinkCells.tile(level, cell);
            var orders = Jdbc.rows(connection, "SELECT span_order FROM " + table + """
                 WHERE map_id = ? AND kind = ? AND tile_level = ? AND cell_x = ? AND cell_y = ? AND cell_z = ? AND span_order > ?
                 ORDER BY map_id, kind, tile_level, cell_x, cell_y, cell_z, span_order FETCH FIRST ? ROWS ONLY
                """, row -> row.getLong(1), revision.mapId(), kind.name(), level, tile.x(), tile.y(), tile.z(), after, limit);
            for (long order : orders) {
                candidates.add(order);
                if (candidates.size() > limit) candidates.pollLast();
            }
        }

        var values = new ArrayList<T>();
        for (long order : candidates) {
            var span = Jdbc.one(connection, """
                SELECT * FROM source_shape_span WHERE map_id = ? AND span_order = ?
                    AND first_ordinal <= ? AND (end_ordinal IS NULL OR end_ordinal > ?)
                """, row -> new Span(row.getObject("owner_id", UUID.class), row.getObject("before_id", UUID.class),
                    row.getObject("after_id", UUID.class), new Position(row.getDouble("ax"), row.getDouble("ay"), row.getDouble("az")),
                    new Position(row.getDouble("bx"), row.getDouble("by"), row.getDouble("bz"))),
                revision.mapId(), order, revision.ordinal(), revision.ordinal());
            if (span == null) continue;
            var owner = SourceView.value(connection, SourceTable.of(kind), revision.mapId(), span.owner(),
                historical ? revision.ordinal() : null);
            if (owner instanceof Corridor corridor) {
                var section = new Section(corridor, new Anchor(span.before(), span.from()), new Anchor(span.after(), span.to()));
                if (intersects(span.from(), span.to(), corridor.envelope(), cell)) values.add(type.cast(section));
            } else if (owner instanceof EntryRegion entry) {
                if (intersects(entry, cell)) values.add(type.cast(entry));
            }
        }
        return new Page<>(revision, values, candidates.isEmpty() ? after : candidates.getLast(), candidates.size() < limit);
    }

    private static boolean intersects(EntryRegion entry, Cell cell) {
        return overlaps(entry.min().x(), entry.max().x(), cell.x()) && overlaps(entry.min().y(), entry.max().y(), cell.y())
            && overlaps(entry.min().z(), entry.max().z(), cell.z());
    }

    private static boolean overlaps(double min, double max, long index) {
        return min <= ((double) index + 1) * Cell.SIZE && max >= (double) index * Cell.SIZE;
    }

    private static boolean intersects(Position from, Position to, Envelope envelope, Cell cell) {
        var range = new double[]{0, 1};
        if (!PathLinkCell.clip(range, from.y(), to.y(), (double) cell.y() * Cell.SIZE - envelope.aboveFeet(),
                ((double) cell.y() + 1) * Cell.SIZE + envelope.belowFeet())) return false;

        double ax = Math.clamp(Math.fma(to.x() - from.x(), range[0], from.x()), Math.min(from.x(), to.x()), Math.max(from.x(), to.x()));
        double az = Math.clamp(Math.fma(to.z() - from.z(), range[0], from.z()), Math.min(from.z(), to.z()), Math.max(from.z(), to.z()));
        double bx = Math.clamp(Math.fma(to.x() - from.x(), range[1], from.x()), Math.min(from.x(), to.x()), Math.max(from.x(), to.x()));
        double bz = Math.clamp(Math.fma(to.z() - from.z(), range[1], from.z()), Math.min(from.z(), to.z()), Math.max(from.z(), to.z()));

        double minX = (double) cell.x() * Cell.SIZE;
        double maxX = ((double) cell.x() + 1) * Cell.SIZE;
        double minZ = (double) cell.z() * Cell.SIZE;
        double maxZ = ((double) cell.z() + 1) * Cell.SIZE;
        range[0] = 0;
        range[1] = 1;
        if (PathLinkCell.clip(range, ax, bx, minX, maxX) && PathLinkCell.clip(range, az, bz, minZ, maxZ)) return true;

        double radius = envelope.halfWidth();
        if (Math.hypot(ax - Math.clamp(ax, minX, maxX), az - Math.clamp(az, minZ, maxZ)) <= radius
                || Math.hypot(bx - Math.clamp(bx, minX, maxX), bz - Math.clamp(bz, minZ, maxZ)) <= radius) return true;
        return distance(minX, minZ, ax, az, bx, bz) <= radius || distance(minX, maxZ, ax, az, bx, bz) <= radius
            || distance(maxX, minZ, ax, az, bx, bz) <= radius || distance(maxX, maxZ, ax, az, bx, bz) <= radius;
    }

    private static double distance(double x, double z, double ax, double az, double bx, double bz) {
        double dx = bx - ax;
        double dz = bz - az;
        double length = Math.hypot(dx, dz);
        if (length == 0) return Math.hypot(x - ax, z - az);
        double t = Math.clamp(((x - ax) * (dx / length) + (z - az) * (dz / length)) / length, 0, 1);
        return Math.hypot(x - Math.fma(t, dx, ax), z - Math.fma(t, dz, az));
    }

}
