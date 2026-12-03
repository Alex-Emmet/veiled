package net.methanium.veiled.infrastructure.persistence.h2;

import static net.methanium.veiled.map.persistence.PathSourceRepository.*;

import java.sql.Connection;
import java.sql.SQLException;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.TreeMap;
import java.util.UUID;
import net.methanium.veiled.map.navigation.PathLink;
import net.methanium.veiled.map.persistence.PathLinkCell;

final class SourceLinkCells {
    private static final int[] SHIFTS = {0, 2, 4, 6, 8, 12, 20, 40, 64};
    static final int LEVELS = SHIFTS.length;
    private static final int WORK_PER_CANDIDATE = LEVELS + 3;
    private static final long BYTES_PER_CANDIDATE = LEVELS * 128L + 512;

    private SourceLinkCells() {}

    static String partition() {
        return Arrays.toString(SHIFTS);
    }

    static void replace(Connection connection, UUID map, UUID id, long order) throws SQLException {
        Jdbc.update(connection, "DELETE FROM source_link_cell_current WHERE map_id = ? AND object_id = ?", map, id);
        if (SourceView.value(connection, SourceTable.LINK, map, id, null) instanceof Link(var link)) {
            index(connection, map, order, link);
        }
    }

    static void index(Connection connection, UUID map, long order, PathLink link) throws SQLException {
        var positioned = position(connection, map, link, null);
        var from = positioned.from();
        var to = positioned.to();
        var first = Cell.containing(from);
        var last = Cell.containing(to);
        var lower = new Cell(lower(first.x(), last.x(), Math.min(from.x(), to.x())),
            lower(first.y(), last.y(), Math.min(from.y(), to.y())),
            lower(first.z(), last.z(), Math.min(from.z(), to.z())));
        var upper = new Cell(Math.max(first.x(), last.x()), Math.max(first.y(), last.y()), Math.max(first.z(), last.z()));
        visitTiles(lower, upper, (level, x, y, z) -> {
            Jdbc.update(connection, "INSERT INTO source_link_cell_current VALUES (?, ?, ?, ?, ?, ?, ?)",
                map, level, x, y, z, order, link.id());
            Jdbc.update(connection, "MERGE INTO source_link_cell_history "
                + "KEY (map_id, tile_level, cell_x, cell_y, cell_z, identity_order) VALUES (?, ?, ?, ?, ?, ?, ?)",
                map, level, x, y, z, order, link.id());
        });
    }

    @FunctionalInterface
    interface TileVisitor {
        void visit(int level, long x, long y, long z) throws SQLException;
    }

    static void visitTiles(Cell lower, Cell upper, TileVisitor visitor) throws SQLException {
        var min = lower;
        var max = upper;
        int level = 0;
        // Choose one scale with at most two tiles per axis, even for a map-wide link.
        while (!neighbors(min.x(), max.x()) || !neighbors(min.y(), max.y()) || !neighbors(min.z(), max.z())) {
            level++;
            min = tile(level, lower);
            max = tile(level, upper);
        }

        for (long x = min.x(); ; x++) {
            for (long y = min.y(); ; y++) {
                for (long z = min.z(); ; z++) {
                    visitor.visit(level, x, y, z);
                    if (z == max.z()) break;
                }
                if (y == max.y()) break;
            }
            if (x == max.x()) break;
        }
    }

    static long lower(long first, long last, double coordinate) {
        long min = Math.min(first, last);
        return min != Long.MIN_VALUE && coordinate == (double) min * Cell.SIZE ? min - 1 : min;
    }

    private static boolean neighbors(long min, long max) {
        return min == max || min + 1 == max;
    }

    static Cell tile(int level, Cell cell) {
        int shift = SHIFTS[level];
        if (shift == Long.SIZE) return new Cell(0, 0, 0);
        return new Cell(cell.x() >> shift, cell.y() >> shift, cell.z() >> shift);
    }

    static String scanSql(boolean historical) {
        String table = historical ? "source_link_cell_history" : "source_link_cell_current";
        // H2 stops at the page limit when the ordering matches the full index prefix.
        return "SELECT identity_order, object_id FROM " + table + " USE INDEX (" + table + "_scan)"
            + " WHERE map_id = ? AND tile_level = ? AND cell_x = ? AND cell_y = ? AND cell_z = ?"
            + " AND identity_order > ? AND identity_order <= ?"
            + " ORDER BY map_id, tile_level, cell_x, cell_y, cell_z, identity_order FETCH FIRST ? ROWS ONLY";
    }

    static Page<PositionedLink> page(Connection connection, Revision revision, Long highWater, Cell cell, long after,
                                    Allowance allowance) throws SQLException {
        int limit = (int) Math.min(Math.min(allowance.rows(), (allowance.work() - LEVELS) / WORK_PER_CANDIDATE),
            allowance.decodedBytes() / BYTES_PER_CANDIDATE);
        if (after < -1 || limit <= 0) throw new IllegalArgumentException("Invalid link coverage cursor or allowance");

        var candidates = new TreeMap<Long, UUID>();
        try (var scan = connection.prepareStatement(scanSql(highWater != null))) {
            scan.setObject(1, revision.mapId());
            scan.setLong(6, after);
            scan.setLong(7, highWater == null ? Long.MAX_VALUE : highWater);
            scan.setInt(8, limit);
            for (int level = 0; level < LEVELS; level++) {
                var tile = tile(level, cell);
                scan.setInt(2, level);
                scan.setLong(3, tile.x());
                scan.setLong(4, tile.y());
                scan.setLong(5, tile.z());
                try (var rows = scan.executeQuery()) {
                    while (rows.next()) {
                        candidates.put(rows.getLong(1), rows.getObject(2, UUID.class));
                        if (candidates.size() > limit) candidates.pollLastEntry();
                    }
                }
            }
        }

        var values = new ArrayList<PositionedLink>();
        Long ordinal = highWater == null ? null : revision.ordinal();
        for (UUID id : candidates.values()) {
            if (!(SourceView.value(connection, SourceTable.LINK, revision.mapId(), id, ordinal) instanceof Link(var link))) continue;
            var positioned = position(connection, revision.mapId(), link, ordinal);
            if (PathLinkCell.intersects(cell, positioned)) values.add(positioned);
        }
        return new Page<>(revision, values, candidates.isEmpty() ? after : candidates.lastKey(), candidates.size() < limit);
    }

    private static PositionedLink position(Connection connection, UUID map, PathLink link, Long ordinal) throws SQLException {
        if (SourceView.value(connection, SourceTable.POINT, map, link.fromId(), ordinal) instanceof Point(var from)
                && SourceView.value(connection, SourceTable.POINT, map, link.toId(), ordinal) instanceof Point(var to)) {
            return new PositionedLink(link, from, to);
        }
        throw new SQLException("Missing endpoint for source link " + link.id());
    }
}
