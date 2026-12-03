package net.methanium.veiled.infrastructure.persistence.h2;

import static net.methanium.veiled.infrastructure.persistence.h2.SourceEdits.*;
import static net.methanium.veiled.map.persistence.PathSourceRepository.*;

import java.sql.SQLException;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import net.methanium.veiled.map.navigation.PathLink;
import net.methanium.veiled.map.navigation.PathPoint;
import net.methanium.veiled.map.persistence.AuthoredNavigation.*;

final class AuthoredSourceChanges {
    private static final SourceTable CORRIDORS = SourceTable.CORRIDOR;
    private static final SourceTable CONTROLS = SourceTable.CONTROL;
    private static final SourceTable GATES = SourceTable.GATE;
    private static final SourceTable ENTRIES = SourceTable.ENTRY_REGION;
    private static final SourceTable BINDINGS = SourceTable.ENTRY_BINDING;
    private static final SourceTable MEMBERS = SourceTable.ORIGIN_MEMBER;
    private static final SourceTable ROUTES = SourceTable.REQUIRED_ROUTE;

    private record Children(SourceTable table, String column, UUID owner) {}
    private record Interval(int section, double fraction) implements Comparable<Interval> {
        @Override public int compareTo(Interval other) {
            int order = Integer.compare(section, other.section);
            return order == 0 ? Double.compare(fraction, other.fraction) : order;
        }
    }

    private final Plan plan;
    private final int allowance;
    private final Map<Children, List<Value>> storedChildren = new HashMap<>();
    private final Map<Children, List<Value>> pendingChildren = new HashMap<>();
    private final Map<UUID, List<Section>> coverage = new LinkedHashMap<>();
    private final HashSet<UUID> dirtyCorridors = new HashSet<>();
    private final HashSet<UUID> dirtyEntries = new HashSet<>();
    private long remaining;

    AuthoredSourceChanges(Plan plan, int allowance) {
        this.plan = plan;
        this.allowance = allowance;
        this.remaining = allowance;
        for (var value : plan.changes.values()) {
            switch (value) {
                case Approach(var id, var destination, var point) -> {
                    queue(new Children(SourceTable.APPROACH, "point_id", point), value);
                    queue(new Children(SourceTable.APPROACH, "destination_id", destination), value);
                }
                case Row row -> visitAuthoredOwners(row, (table, column, owner) ->
                    queue(new Children(table, column, owner), value));
                case null, default -> {}
            }
        }
    }

    private void queue(Children owner, Value child) {
        pendingChildren.computeIfAbsent(owner, ignored -> new ArrayList<>()).add(child);
    }

    void validate() throws SQLException, InvalidEdit {
        for (var key : List.copyOf(plan.changes.keySet())) {
            if (plan.changes.get(key) != null) continue;
            switch (key.kind()) {
                case POINT -> {
                    remove(GATES, "point_id", key.id());
                    remove(MEMBERS, "origin_id", key.id());
                }
                case ENTRY_REGION -> {
                    remove(BINDINGS, "entry_id", key.id());
                    remove(MEMBERS, "origin_id", key.id());
                }
                case DESTINATION -> remove(ROUTES, "destination_id", key.id());
                case ORIGIN_DOMAIN -> {
                    remove(MEMBERS, "domain_id", key.id());
                    remove(ROUTES, "domain_id", key.id());
                }
                case ROUTING -> throw new InvalidEdit();
                default -> {}
            }
        }

        for (var key : List.copyOf(plan.changes.keySet())) {
            switch (key.kind()) {
                case POINT, DESTINATION -> {
                    if (plan.current(key) == null || Jdbc.one(plan.connection, "SELECT object_id FROM " + CORRIDORS.current
                            + " WHERE map_id = ? AND owner_kind = 'APPROACH' FETCH FIRST ROW ONLY",
                            row -> row.getObject(1, UUID.class), plan.map) == null) continue;
                    var column = key.kind() == Kind.POINT ? "point_id" : "destination_id";
                    for (var value : owned(SourceTable.APPROACH, column, key.id())) {
                        markOwner(value.id(), plan.changes.get(key) == null);
                    }
                }
                case LINK, APPROACH -> markOwner(key.id(), plan.changes.get(key) == null);
                default -> {}
            }
        }
        for (var link : plan.coverage) markOwner(link.id(), plan.effective(link) == null);

        for (var key : List.copyOf(plan.changes.keySet())) {
            Value value = plan.changes.get(key);
            if (key.kind() == Kind.CORRIDOR && value == null) {
                remove(CONTROLS, "corridor_id", key.id());
                remove(BINDINGS, "corridor_id", key.id());
            }
            mark(key, value);
        }

        for (var key : List.copyOf(plan.changes.keySet())) {
            if (plan.changes.get(key) instanceof Row row) {
                if (effective(Kind.ROUTING, plan.map) == null) throw new InvalidEdit();
                validateRow(row);
            }
        }
        for (UUID id : dirtyCorridors.stream().sorted().toList()) {
            if (effective(Kind.CORRIDOR, id) instanceof Corridor corridor) {
                var sections = shape(corridor);
                validateBindings(corridor, sections);
                coverage.put(id, sections);
            } else {
                coverage.put(id, List.of());
            }
        }
        for (UUID id : dirtyEntries) {
            if (effective(Kind.ENTRY_REGION, id) instanceof EntryRegion entry) {
                SourceShapeCells.bounds(entry.min(), entry.max());
            }
        }
    }

    private void mark(Key key, Value value) throws SQLException {
        switch (key.kind()) {
            case CORRIDOR -> dirtyCorridors.add(key.id());
            case ENTRY_REGION -> dirtyEntries.add(key.id());
            case CONTROL -> {
                if (plan.current(key) instanceof Control old) dirtyCorridors.add(old.corridorId());
                if (value instanceof Control row) dirtyCorridors.add(row.corridorId());
            }
            case ENTRY_BINDING -> {
                if (value instanceof EntryBinding row) dirtyCorridors.add(row.corridorId());
            }
            default -> {}
        }
    }

    private void markOwner(UUID owner, boolean deleted) throws SQLException {
        for (var value : owned(CORRIDORS, "owner_id", owner)) {
            if (deleted) remove(value);
            dirtyCorridors.add(value.id());
        }
    }

    private void remove(SourceTable table, String column, UUID owner) throws SQLException {
        for (var child : owned(table, column, owner)) remove(child);
    }

    private void remove(Value child) throws SQLException {
        var key = new Key(child.kind(), child.id());
        if (plan.current(key) != null) plan.changes.put(key, null);
        else plan.changes.remove(key);
        if (plan.changes.size() > allowance) throw new EditAllowanceExceeded();
    }

    private List<Value> owned(SourceTable table, String column, UUID owner) throws SQLException {
        var key = new Children(table, column, owner);
        var candidates = storedChildren.get(key);
        if (candidates == null) {
            candidates = Jdbc.rows(plan.connection, "SELECT * FROM " + table.current
                + " WHERE map_id = ? AND " + column + " = ?"
                + " ORDER BY map_id, " + column + ", identity_order FETCH FIRST ? ROWS ONLY",
                table::decode, plan.map, owner, remaining + 1);
            if (candidates.size() > remaining) throw new EditAllowanceExceeded();
            remaining -= candidates.size();
            storedChildren.put(key, candidates);
        }

        Kind kind = Kind.valueOf(table.name());
        var values = new ArrayList<Value>();
        for (var candidate : candidates) {
            if (!plan.changes.containsKey(new Key(kind, candidate.id()))) values.add(candidate);
        }
        for (var pending : pendingChildren.getOrDefault(key, List.of())) {
            if (plan.changes.get(new Key(kind, pending.id())) == pending) values.add(pending);
        }
        return values;
    }

    private void validateRow(Row value) throws SQLException, InvalidEdit {
        switch (value) {
            case RoutingSettings row -> {
                if (!row.id().equals(plan.map)) throw new InvalidEdit();
            }
            case Corridor row -> {
                var same = owned(CORRIDORS, "owner_id", row.owner().id());
                if (same.size() != 1) throw new InvalidEdit();
            }
            case Control row -> require(Kind.CORRIDOR, row.corridorId());
            case Gate row -> {
                require(Kind.POINT, row.pointId());
                if (owned(GATES, "point_id", row.pointId()).size() != 1) throw new InvalidEdit();
            }
            case EntryRegion ignored -> {}
            case EntryBinding row -> {
                require(Kind.CORRIDOR, row.corridorId());
                require(Kind.ENTRY_REGION, row.entryRegionId());
            }
            case OriginDomain ignored -> {}
            case OriginMember row -> {
                require(Kind.ORIGIN_DOMAIN, row.domainId());
                require(row.originKind() == OriginKind.POINT ? Kind.POINT : Kind.ENTRY_REGION, row.originId());
                if (owned(MEMBERS, "origin_id", row.originId()).stream().map(OriginMember.class::cast)
                        .filter(member -> member.domainId().equals(row.domainId())).count() != 1) throw new InvalidEdit();
            }
            case RequiredRoute row -> {
                require(Kind.ORIGIN_DOMAIN, row.domainId());
                require(Kind.DESTINATION, row.destinationId());
            }
        }
    }

    private List<Section> shape(Corridor corridor) throws SQLException, InvalidEdit {
        var controls = owned(CONTROLS, "corridor_id", corridor.id()).stream().map(Control.class::cast)
            .sorted(java.util.Comparator.comparingLong(Control::sequence)).toList();
        var anchors = new ArrayList<Anchor>(controls.size() + 2);
        PathLink link = null;
        Destination target = null;
        switch (corridor.owner().kind()) {
            case LINK -> {
                link = ((Link) require(Kind.LINK, corridor.owner().id())).value();
                anchors.add(point(link.fromId()));
            }
            case APPROACH -> {
                var approach = (Approach) require(Kind.APPROACH, corridor.owner().id());
                anchors.add(point(approach.pointId()));
                target = (Destination) require(Kind.DESTINATION, approach.destinationId());
            }
        }
        long sequence = -1;
        for (int i = 0; i < controls.size(); i++) {
            var control = controls.get(i);
            boolean finalAnchor = target != null && i == controls.size() - 1;
            if (control.sequence() <= sequence || finalAnchor != (control.role() == ControlRole.TERMINAL_ANCHOR)) {
                throw new InvalidEdit();
            }
            anchors.add(new Anchor(control.id(), control.position()));
            sequence = control.sequence();
        }
        if (link != null) {
            anchors.add(point(link.toId()));
        } else {
            var end = anchors.getLast().position();
            if (!target.target().target().contains(end.x(), end.y(), end.z())) throw new InvalidEdit();
        }

        var sections = new ArrayList<Section>(anchors.size() - 1);
        for (int i = 1; i < anchors.size(); i++) {
            var from = anchors.get(i - 1);
            var to = anchors.get(i);
            if (from.position().equals(to.position())) throw new InvalidEdit();
            var section = new Section(corridor, from, to);
            SourceShapeCells.bounds(section);
            sections.add(section);
        }
        return List.copyOf(sections);
    }

    private void validateBindings(Corridor corridor, List<Section> sections) throws SQLException, InvalidEdit {
        var ordered = new HashMap<UUID, Integer>();
        for (int i = 0; i < sections.size(); i++) ordered.put(sections.get(i).from().id(), i);
        var owner = corridor.owner();
        var link = owner.kind() == OwnerKind.LINK ? (Link) require(Kind.LINK, owner.id()) : null;
        for (var value : owned(BINDINGS, "corridor_id", corridor.id())) {
            var binding = (EntryBinding) value;
            require(Kind.ENTRY_REGION, binding.entryRegionId());
            int order = location(binding.first(), ordered, sections).compareTo(location(binding.last(), ordered, sections));
            if (binding.direction() == Direction.FORWARD ? order > 0
                    : order < 0 || link == null || link.value().direction() != PathLink.Direction.BOTH) {
                throw new InvalidEdit();
            }
        }
    }

    private static Interval location(ShapeLocation location, Map<UUID, Integer> ordered, List<Section> sections)
            throws InvalidEdit {
        var index = ordered.get(location.before());
        if (index == null || !sections.get(index).to().id().equals(location.after())) throw new InvalidEdit();
        return location.fraction() == 1 ? new Interval(index + 1, 0) : new Interval(index, location.fraction());
    }

    private Anchor point(UUID id) throws SQLException, InvalidEdit {
        PathPoint point = ((Point) require(Kind.POINT, id)).value();
        return new Anchor(id, new Position(point.x(), point.y(), point.z()));
    }

    private Value effective(Kind kind, UUID id) throws SQLException {
        return plan.effective(new Key(kind, id));
    }

    private Value require(Kind kind, UUID id) throws SQLException, InvalidEdit {
        var value = effective(kind, id);
        if (value == null) throw new InvalidEdit();
        return value;
    }

    void index(long ordinal) throws SQLException {
        for (var owner : coverage.entrySet()) {
            SourceShapeCells.close(plan.connection, plan.map, owner.getKey(), ordinal);
            for (var section : owner.getValue()) SourceShapeCells.insert(plan.connection, plan.map, ordinal, section);
        }
        for (UUID id : dirtyEntries.stream().sorted().toList()) {
            SourceShapeCells.close(plan.connection, plan.map, id, ordinal);
            if (effective(Kind.ENTRY_REGION, id) instanceof EntryRegion entry) {
                SourceShapeCells.insert(plan.connection, plan.map, ordinal, entry);
            }
        }
    }
}
