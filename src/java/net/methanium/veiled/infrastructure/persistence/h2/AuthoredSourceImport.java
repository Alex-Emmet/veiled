package net.methanium.veiled.infrastructure.persistence.h2;

import static net.methanium.veiled.map.persistence.PathSourceRepository.*;

import java.sql.Connection;
import java.sql.SQLException;
import java.util.List;
import java.util.UUID;
import net.methanium.veiled.map.navigation.PathLink;
import net.methanium.veiled.map.persistence.AuthoredNavigation.*;

final class AuthoredSourceImport {
    private static final int PAGE_ROWS = 128;

    private record Candidate(long order, Row value) {}
    private record Chain(Anchor start, Anchor end, Destination terminal, boolean reversible) {}
    private record Location(long sequence, boolean end, double fraction) implements Comparable<Location> {
        @Override public int compareTo(Location other) {
            if (end != other.end) return end ? 1 : -1;
            int order = Long.compare(sequence, other.sequence);
            return order == 0 ? Double.compare(fraction, other.fraction) : order;
        }
    }

    private final Connection connection;
    private final Revision revision;
    private final Runnable checkpoint;

    private AuthoredSourceImport(Connection connection, Revision revision, Runnable checkpoint) {
        this.connection = connection;
        this.revision = revision;
        this.checkpoint = checkpoint;
    }

    static void index(Connection connection, Revision revision, Runnable checkpoint) throws SQLException {
        var reader = new AuthoredSourceImport(connection, revision, checkpoint);
        reader.require(Kind.ROUTING, revision.mapId(), RoutingSettings.class);
        for (var table : SourceTable.values()) {
            if (!Kind.valueOf(table.name()).authoredNavigation()) continue;
            long after = -1;
            while (true) {
                checkpoint.run();
                var rows = Jdbc.rows(connection, "SELECT * FROM " + table.current
                    + " WHERE map_id = ? AND identity_order > ? ORDER BY identity_order FETCH FIRST ? ROWS ONLY",
                    row -> new Candidate(row.getLong("identity_order"), (Row) table.decode(row)),
                    revision.mapId(), after, PAGE_ROWS);
                if (rows.isEmpty()) break;
                for (var row : rows) reader.validate(row.value());
                after = rows.getLast().order();
            }
        }
    }

    private void validate(Row value) throws SQLException {
        checkpoint.run();
        try {
            switch (value) {
                case RoutingSettings ignored -> {}
                case Corridor row -> shape(row);
                case Control row -> require(Kind.CORRIDOR, row.corridorId(), Corridor.class);
                case Gate row -> require(Kind.POINT, row.pointId(), Point.class);
                case EntryRegion row -> SourceShapeCells.insert(connection, revision.mapId(), revision.ordinal(), row);
                case EntryBinding row -> binding(row);
                case OriginDomain ignored -> {}
                case OriginMember row -> {
                    require(Kind.ORIGIN_DOMAIN, row.domainId(), OriginDomain.class);
                    if (row.originKind() == OriginKind.POINT) require(Kind.POINT, row.originId(), Point.class);
                    else require(Kind.ENTRY_REGION, row.originId(), EntryRegion.class);
                }
                case RequiredRoute row -> {
                    require(Kind.ORIGIN_DOMAIN, row.domainId(), OriginDomain.class);
                    require(Kind.DESTINATION, row.destinationId(), Destination.class);
                }
            }
        } catch (IllegalArgumentException invalid) {
            throw new SQLException("Invalid authored " + value.kind() + " " + value.id(), invalid);
        }
    }

    private void shape(Corridor corridor) throws SQLException {
        var chain = chain(corridor);
        var previous = chain.start();
        ControlRole previousRole = ControlRole.WAYPOINT;
        for (long sequence = -1; ; ) {
            checkpoint.run();
            var controls = controlsAfter(corridor, sequence, PAGE_ROWS);
            if (controls.isEmpty()) break;
            for (var control : controls) {
                if (previousRole == ControlRole.TERMINAL_ANCHOR
                        || chain.terminal() == null && control.role() == ControlRole.TERMINAL_ANCHOR) {
                    throw new IllegalArgumentException("Invalid terminal anchor order");
                }
                var next = new Anchor(control.id(), control.position());
                section(corridor, previous, next);
                previous = next;
                previousRole = control.role();
            }
            sequence = controls.getLast().sequence();
        }

        if (chain.end() != null) {
            section(corridor, previous, chain.end());
        } else {
            var end = previous.position();
            if ((!previous.id().equals(chain.start().id()) && previousRole != ControlRole.TERMINAL_ANCHOR)
                    || !chain.terminal().target().target().contains(end.x(), end.y(), end.z())) {
                throw new IllegalArgumentException("Terminal corridor lacks an anchor inside its destination");
            }
        }
    }

    private void section(Corridor corridor, Anchor first, Anchor second) throws SQLException {
        if (first.position().equals(second.position())) throw new IllegalArgumentException("Coincident corridor anchors");
        SourceShapeCells.insert(connection, revision.mapId(), revision.ordinal(), new Section(corridor, first, second));
    }

    private void binding(EntryBinding binding) throws SQLException {
        var corridor = require(Kind.CORRIDOR, binding.corridorId(), Corridor.class);
        require(Kind.ENTRY_REGION, binding.entryRegionId(), EntryRegion.class);
        var chain = chain(corridor);
        var first = location(corridor, chain, binding.first());
        var last = location(corridor, chain, binding.last());
        if (binding.direction() == Direction.FORWARD ? first.compareTo(last) > 0
                : !chain.reversible() || first.compareTo(last) < 0) {
            throw new IllegalArgumentException("Entry interval has the wrong direction");
        }
    }

    private Location location(Corridor corridor, Chain chain, ShapeLocation location) throws SQLException {
        long sequence = -1;
        if (!location.before().equals(chain.start().id())) {
            var before = require(Kind.CONTROL, location.before(), Control.class);
            if (!before.corridorId().equals(corridor.id())) throw new IllegalArgumentException("Foreign section anchor");
            sequence = before.sequence();
        }

        var controls = controlsAfter(corridor, sequence, 1);
        var after = controls.isEmpty() ? null : controls.getFirst();
        UUID afterId = after == null ? chain.end() == null ? null : chain.end().id() : after.id();
        if (!location.after().equals(afterId)) throw new IllegalArgumentException("Section anchors are not adjacent");
        if (location.fraction() != 1) return new Location(sequence, false, location.fraction());
        return after == null ? new Location(0, true, 0) : new Location(after.sequence(), false, 0);
    }

    private List<Control> controlsAfter(Corridor corridor, long sequence, int limit) throws SQLException {
        return Jdbc.rows(connection, "SELECT * FROM " + SourceTable.CONTROL.current
            + " WHERE map_id = ? AND corridor_id = ? AND sequence_key > ?"
            + " ORDER BY sequence_key FETCH FIRST ? ROWS ONLY",
            row -> (Control) SourceTable.CONTROL.decode(row), revision.mapId(), corridor.id(), sequence, limit);
    }

    private Chain chain(Corridor corridor) throws SQLException {
        return switch (corridor.owner().kind()) {
            case LINK -> {
                var link = require(Kind.LINK, corridor.owner().id(), Link.class).value();
                yield new Chain(point(link.fromId()), point(link.toId()), null, link.direction() == PathLink.Direction.BOTH);
            }
            case APPROACH -> {
                var approach = require(Kind.APPROACH, corridor.owner().id(), Approach.class);
                yield new Chain(point(approach.pointId()), null,
                    require(Kind.DESTINATION, approach.destinationId(), Destination.class), false);
            }
        };
    }

    private Anchor point(UUID id) throws SQLException {
        var point = require(Kind.POINT, id, Point.class).value();
        return new Anchor(id, new Position(point.x(), point.y(), point.z()));
    }

    private <T> T require(Kind kind, UUID id, Class<T> type) throws SQLException {
        var value = SourceView.value(connection, SourceTable.of(kind), revision.mapId(), id, null);
        if (value == null) throw new SQLException("Missing live " + kind + " " + id + " in authored source");
        return type.cast(value);
    }
}
