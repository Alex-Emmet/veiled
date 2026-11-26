package net.methanium.veiled.infrastructure.persistence.h2;

import static net.methanium.veiled.map.persistence.PathSourceRepository.*;

import java.sql.Connection;
import java.sql.SQLException;
import java.util.ArrayList;
import java.util.List;
import java.util.Objects;
import java.util.Optional;
import java.util.UUID;
import java.util.function.Function;
import java.util.function.Predicate;
import net.methanium.veiled.map.navigation.PathLink;
import net.methanium.veiled.map.navigation.PathPoint;

final class SourceView implements View {
    private record Identity(UUID id, long order) {}
    private record TypedIdentity(Kind kind, UUID id, long order) {}
    private record Filter(String table, List<String> columns, Object[] keys, Predicate<Value> matches) {}

    private final H2SourceDatabase database;
    private final Revision revision;
    private final Long highWater;
    private final Runnable release;
    private boolean closed;

    SourceView(H2SourceDatabase database, Revision revision, Long highWater, Runnable release) {
        this.database = database;
        this.revision = revision;
        this.highWater = highWater;
        this.release = release;
    }

    @Override public Revision revision() { return revision; }

    @Override
    public Optional<PathPoint> point(UUID pointId) {
        return get(Kind.POINT, pointId, value -> ((Point) value).value());
    }

    @Override
    public Optional<Destination> destination(UUID objectId) {
        return get(Kind.DESTINATION, objectId, Destination.class::cast);
    }

    @Override
    public Optional<Policy> policy(UUID destinationId) {
        return get(Kind.POLICY, destinationId, Policy.class::cast);
    }

    @Override
    public Page<PathPoint> points(long after, Allowance allowance) {
        return page(Kind.POINT, after, allowance, null, value -> ((Point) value).value());
    }

    @Override
    public Page<PathPoint> points(Cell cell, long after, Allowance allowance) {
        var filter = new Filter(highWater == null ? SourceTable.POINT.current + " USE INDEX (source_point_cell)" : "source_cell_history",
            List.of("cell_x", "cell_y", "cell_z"), new Object[]{cell.x(), cell.y(), cell.z()},
            value -> cell.equals(Cell.containing(((Point) value).value())));
        return page(Kind.POINT, after, allowance, filter, value -> ((Point) value).value());
    }

    @Override
    public Page<PathLink> links(long after, Allowance allowance) {
        return page(Kind.LINK, after, allowance, null, value -> ((Link) value).value());
    }

    @Override
    public Page<PositionedLink> links(Cell cell, long after, Allowance allowance) {
        Objects.requireNonNull(cell);
        return read(connection -> SourceLinkCells.page(connection, revision, highWater, cell, after, allowance));
    }

    @Override
    public Page<Destination> destinations(long after, Allowance allowance) {
        return page(Kind.DESTINATION, after, allowance, null, Destination.class::cast);
    }

    @Override
    public Page<Approach> approaches(long after, Allowance allowance) {
        return page(Kind.APPROACH, after, allowance, null, Approach.class::cast);
    }

    @Override
    public Page<Tombstone> tombstones(long after, Allowance allowance) {
        if (after < -1) throw new IllegalArgumentException("Invalid source cursor");
        int limit = (int) Math.min(Math.min(allowance.rows(), allowance.work() / 2), allowance.decodedBytes() / 1_024);
        if (limit == 0) throw new IllegalArgumentException("Read allowance cannot admit one tombstone lookup");

        return read(connection -> {
            var identities = Jdbc.rows(connection, """
                SELECT object_kind, object_id, identity_order FROM source_identity
                WHERE map_id = ? AND identity_order > ? AND identity_order <= ? AND created_ordinal <= ?
                ORDER BY map_id, identity_order FETCH FIRST ? ROWS ONLY
                """, row -> new TypedIdentity(Kind.valueOf(row.getString(1)), row.getObject(2, UUID.class), row.getLong(3)),
                revision.mapId(), after, highWater == null ? Long.MAX_VALUE : highWater, revision.ordinal(), limit);
            var values = new ArrayList<Tombstone>();
            var ordinal = highWater == null ? null : revision.ordinal();
            for (var identity : identities) {
                if (value(connection, SourceTable.of(identity.kind()), revision.mapId(), identity.id(), ordinal) == null) {
                    values.add(new Tombstone(identity.kind(), identity.id()));
                }
            }
            return new Page<>(revision, values, identities.isEmpty() ? after : identities.getLast().order(), identities.size() < limit);
        });
    }

    @Override
    public Page<PathLink> incidentLinks(UUID pointId, long after, Allowance allowance) {
        var filter = new Filter(highWater == null ? "source_link_endpoint_current" : "source_link_endpoint_history",
            List.of("endpoint_id"), new Object[]{Objects.requireNonNull(pointId)}, value -> ((Link) value).value().touches(pointId));
        return page(Kind.LINK, after, allowance, filter, value -> ((Link) value).value());
    }

    @Override
    public Page<Approach> approaches(UUID destinationId, long after, Allowance allowance) {
        var filter = new Filter(highWater == null ? SourceTable.APPROACH.current + " USE INDEX (source_approach_destination)" : "source_approach_destination_history",
            List.of("destination_id"), new Object[]{Objects.requireNonNull(destinationId)},
            value -> ((Approach) value).destinationId().equals(destinationId));
        return page(Kind.APPROACH, after, allowance, filter, Approach.class::cast);
    }

    private <T> Optional<T> get(Kind kind, UUID id, Function<Value, T> map) {
        Objects.requireNonNull(id);
        return read(connection -> Optional.ofNullable(value(connection, SourceTable.of(kind), revision.mapId(), id,
            highWater == null ? null : revision.ordinal())).map(map));
    }

    private <T> Page<T> page(Kind kind, long after, Allowance allowance, Filter filter, Function<Value, T> map) {
        if (after < -1) throw new IllegalArgumentException("Invalid source cursor");
        var table = SourceTable.of(kind);
        int limit = (int) Math.min(Math.min(allowance.rows(), allowance.work() / 2), allowance.decodedBytes() / table.decodedBytes);
        if (limit == 0) throw new IllegalArgumentException("Read allowance cannot admit one source value and its lookup");
        return read(connection -> {
            String from = highWater == null ? table.current : "source_identity USE INDEX (source_identity_scan)";
            String condition = highWater == null ? "" : " AND object_kind = ? AND created_ordinal <= ?";
            String order = "map_id";
            var parameters = new ArrayList<Object>();
            parameters.add(revision.mapId());
            if (filter != null) {
                from = filter.table();
                condition = " AND " + String.join(" = ? AND ", filter.columns()) + " = ?";
                order += ", " + String.join(", ", filter.columns());
                java.util.Collections.addAll(parameters, filter.keys());
            } else if (highWater != null) {
                order += ", object_kind";
                parameters.add(kind.name());
                parameters.add(revision.ordinal());
            }

            parameters.add(after);
            if (highWater != null) parameters.add(highWater);
            parameters.add(limit);

            String upper = highWater == null ? "" : " AND identity_order <= ?";
            var identities = Jdbc.rows(connection, "SELECT object_id, identity_order FROM " + from
                + " WHERE map_id = ?" + condition + " AND identity_order > ?" + upper
                + " ORDER BY " + order + ", identity_order FETCH FIRST ? ROWS ONLY",
                row -> new Identity(row.getObject(1, UUID.class), row.getLong(2)), parameters.toArray());

            var values = new ArrayList<T>();
            for (var identity : identities) {
                Value item = value(connection, table, revision.mapId(), identity.id(), highWater == null ? null : revision.ordinal());
                if (item != null && (filter == null || filter.matches().test(item))) values.add(map.apply(item));
            }
            return new Page<>(revision, values, identities.isEmpty() ? after : identities.getLast().order(), identities.size() < limit);
        });
    }

    static Value value(Connection connection, SourceTable table, UUID map, UUID id, Long ordinal) throws SQLException {
        if (ordinal == null) {
            return Jdbc.one(connection, "SELECT * FROM " + table.current + " WHERE map_id = ? AND object_id = ?",
                table::decode, map, id);
        }
        return Jdbc.one(connection, predecessorSql(table),
            row -> row.getBoolean("deleted") ? null : table.decode(row), map, id, ordinal);
    }

    static String predecessorSql(SourceTable table) {
        return "SELECT * FROM " + table.history + " USE INDEX (" + table.predecessor + ")"
            + " WHERE map_id = ? AND object_id = ? AND ordinal <= ? ORDER BY map_id, object_id, ordinal DESC FETCH FIRST ROW ONLY";
    }

    private synchronized <T> T read(H2SourceDatabase.Task<T> task) {
        if (closed) throw new RepositoryFailure("Source view is closed");
        return Jdbc.sourceCall(() -> database.read(connection -> {
            if (highWater == null) verifyHead(connection);
            T result;
            try {
                result = task.run(connection);
            } catch (SQLException failure) {
                if (highWater == null) verifyHead(connection);
                throw failure;
            }
            if (highWater == null) verifyHead(connection);
            return result;
        }));
    }

    private void verifyHead(Connection connection) throws SQLException {
        var observed = Jdbc.one(connection, """
            SELECT m.draft_ordinal FROM map_catalog m
            WHERE m.map_id = ? AND NOT EXISTS (SELECT 1 FROM map_storage.retired_map r WHERE r.map_id = m.map_id)
            """, row -> new Revision(revision.mapId(), row.getLong(1)), revision.mapId());
        if (observed == null) throw new RepositoryFailure("Current source is unavailable: " + revision.mapId());
        if (!revision.equals(observed)) throw new HeadConflict(revision, observed);
    }

    @Override
    public synchronized void close() {
        if (closed) return;
        closed = true;
        release.run();
    }
}
