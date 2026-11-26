package net.methanium.veiled.infrastructure.persistence.h2;

import static net.methanium.veiled.map.persistence.PathSourceRepository.*;

import java.io.DataOutputStream;
import java.io.IOException;
import java.io.OutputStream;
import java.security.DigestOutputStream;
import java.security.MessageDigest;
import java.sql.Connection;
import java.sql.SQLException;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import net.methanium.veiled.hosting.catalogue.archive.PackageHashes;
import net.methanium.veiled.map.navigation.PathPoint;

final class SourceEdits {
    record Command(Operation edit, List<Change> changes, byte[] fingerprint) {}
    record Head(long ordinal, long nextIdentityOrder) {}
    private record Key(Kind kind, UUID id) {}
    private record Identity(Kind kind, long order) {}
    private record Pair(Kind kind, UUID first, UUID second) {}

    static final class InvalidEdit extends Exception {}

    static Command prepare(Operation edit, int maxChanges) {
        if (maxChanges < 1) throw new IllegalArgumentException("Invalid edit allowance");
        if (edit instanceof Edit rows && rows.changes().size() > maxChanges) throw new EditAllowanceExceeded();
        var changes = edit instanceof Edit rows ? rows.changes().stream()
            .sorted(Comparator.comparing(Change::kind).thenComparing(Change::id)).toList() : List.<Change>of();
        var digest = PackageHashes.sha256Digest();
        try (var bytes = new DataOutputStream(new DigestOutputStream(OutputStream.nullOutputStream(), digest))) {
            bytes.writeUTF(edit instanceof PathCommand ? "veiled:path-authoring:v1" : "veiled:path-source-edit:v1");
            uuid(bytes, edit.expected().mapId());
            bytes.writeLong(edit.expected().ordinal());
            uuid(bytes, edit.actorId());
            if (edit instanceof PathCommand path) PathCommands.fingerprint(bytes, path.action());
            else bytes.writeInt(changes.size());
            for (var change : changes) {
                bytes.writeUTF(change.kind().name());
                uuid(bytes, change.id());
                bytes.writeBoolean(change instanceof Put);
                if (change instanceof Put(var value)) {
                    // The payload fields include the versioned cell partition and canonical link pair.
                    for (var field : SourceTable.fields(value)) {
                        switch (field) {
                            case UUID id -> uuid(bytes, id);
                            case String name -> bytes.writeUTF(name);
                            case Long number -> bytes.writeLong(number);
                            case Integer number -> bytes.writeInt(number);
                            case Double number -> bytes.writeDouble(number);
                            default -> throw new IllegalStateException("Unknown source fingerprint field");
                        }
                    }
                }
            }
        } catch (IOException impossible) {
            throw new IllegalStateException("Could not fingerprint source edit", impossible);
        }
        return new Command(edit, changes, digest.digest());
    }

    static void uuid(DataOutputStream bytes, UUID id) throws IOException {
        bytes.writeLong(id.getMostSignificantBits());
        bytes.writeLong(id.getLeastSignificantBits());
    }

    static Head lock(Connection connection, UUID map) throws SQLException {
        var head = Jdbc.one(connection, """
            SELECT draft_ordinal, next_identity_order FROM map_catalog WHERE map_id = ? FOR UPDATE
            """, row -> new Head(row.getLong(1), row.getLong(2)), map);
        if (head == null) throw new SQLException("Unknown source map " + map);
        return head;
    }

    static Outcome replay(Connection connection, Command command) throws SQLException {
        var edit = command.edit();
        UUID map = edit.expected().mapId();
        return Jdbc.one(connection, "SELECT * FROM map_operation WHERE map_id = ? AND operation_id = ?", row -> {
            if (!edit.actorId().equals(row.getObject("actor_id", UUID.class))
                    || !MessageDigest.isEqual(command.fingerprint(), row.getBytes("payload_digest"))) {
                throw new OperationIdConflict(edit.operationId());
            }
            Long committed = row.getObject("committed_ordinal", Long.class);
            return new Outcome(OutcomeKind.valueOf(row.getString("outcome_kind")), new Revision(map, row.getLong("observed_ordinal")),
                Optional.ofNullable(committed).map(ordinal -> new Revision(map, ordinal)));
        }, map, edit.operationId());
    }

    static Outcome write(Connection connection, Command command, int allowance) throws SQLException {
        var edit = command.edit();
        UUID map = edit.expected().mapId();
        var head = lock(connection, map);
        var prior = replay(connection, command);
        if (prior != null) return prior;
        if (MapRetirements.contains(connection, map) || head.ordinal() != edit.expected().ordinal()) {
            return receipt(connection, command, OutcomeKind.HEAD_CONFLICT, head.ordinal(), null);
        }

        var changes = new LinkedHashMap<Key, Value>();
        var plan = new Plan(connection, map, changes);
        try {
            var requested = edit instanceof PathCommand path
                ? PathCommands.resolve(connection, map, path.action(), allowance) : command.changes();
            if (requested.size() > allowance) throw new EditAllowanceExceeded();
            for (var change : requested) {
                var key = new Key(change.kind(), change.id());
                if (changes.containsKey(key)) throw new InvalidEdit();
                Value old = plan.current(key);
                if (change instanceof Put(var value)) {
                    changes.put(key, value);
                } else {
                    if (old == null || change.kind() == Kind.POLICY) throw new InvalidEdit();
                    changes.put(key, null);
                }
                plan.checkIdentity(key);
            }
            plan.validate(allowance);
        } catch (InvalidEdit | IllegalArgumentException failure) {
            return receipt(connection, command, OutcomeKind.INVALID_EDIT, head.ordinal(), null);
        }

        for (var key : changes.keySet()) plan.identity(key.id());
        changes.entrySet().removeIf(entry -> java.util.Objects.equals(entry.getValue(), plan.originals.get(entry.getKey())));
        if (changes.isEmpty()) return receipt(connection, command, OutcomeKind.APPLIED, head.ordinal(), head.ordinal());

        long ordinal = Math.incrementExact(head.ordinal());
        long nextOrder = head.nextIdentityOrder();
        for (var key : changes.keySet()) {
            if (key.kind() != Kind.POLICY && !plan.identities.containsKey(key.id())) {
                plan.identities.put(key.id(), new Identity(key.kind(), nextOrder));
                plan.created.add(key.id());
                nextOrder = Math.incrementExact(nextOrder);
            }
        }
        Jdbc.update(connection, "INSERT INTO source_revision VALUES (?, ?, ?, ?, ?, TRUE)",
            map, ordinal, head.ordinal(), nextOrder - 1, command.fingerprint());
        for (UUID id : plan.created) {
            var identity = plan.identities.get(id);
            Jdbc.update(connection, "INSERT INTO source_identity VALUES (?, ?, ?, ?, ?)",
                map, id, identity.kind().name(), identity.order(), ordinal);
        }
        for (var key : changes.keySet()) {
            Jdbc.update(connection, "DELETE FROM " + SourceTable.of(key.kind()).current + " WHERE map_id = ? AND object_id = ?", map, key.id());
            if (key.kind() == Kind.LINK) {
                Jdbc.update(connection, "DELETE FROM source_link_endpoint_current WHERE map_id = ? AND object_id = ?", map, key.id());
            }
        }
        for (var change : changes.entrySet()) {
            var key = change.getKey();
            long order = plan.identities.get(key.id()).order();
            var value = change.getValue();
            SourceTable.of(key.kind()).append(connection, map, key.id(), order, ordinal, value);
            if (value != null) index(connection, map, order, value);
            if (key.kind() == Kind.LINK) plan.coverage.add(key);
        }
        for (var key : plan.coverage) {
            SourceLinkCells.replace(connection, map, key.id(), plan.identity(key.id()).order());
        }

        Jdbc.update(connection, "UPDATE map_catalog SET draft_ordinal = ?, next_identity_order = ? WHERE map_id = ?",
            ordinal, nextOrder, map);
        return receipt(connection, command, OutcomeKind.APPLIED, head.ordinal(), ordinal);
    }

    private static Outcome receipt(Connection connection, Command command, OutcomeKind kind, long observed, Long committed) throws SQLException {
        var edit = command.edit();
        UUID map = edit.expected().mapId();
        Jdbc.update(connection, "INSERT INTO map_operation VALUES (?, ?, ?, ?, ?, ?, ?)",
            map, edit.operationId(), edit.actorId(), command.fingerprint(), kind.name(), observed, committed);
        return new Outcome(kind, new Revision(map, observed), Optional.ofNullable(committed).map(ordinal -> new Revision(map, ordinal)));
    }

    static void index(Connection connection, UUID map, long order, Value value) throws SQLException {
        switch (value) {
            case Point(var point) -> {
                var cell = Cell.containing(point);
                Jdbc.update(connection, "MERGE INTO source_cell_history VALUES (?, ?, ?, ?, ?, ?)",
                    map, cell.x(), cell.y(), cell.z(), order, point.id());
            }
            case Link(var link) -> {
                for (var endpoint : List.of(link.fromId(), link.toId())) {
                    Jdbc.update(connection, "INSERT INTO source_link_endpoint_current VALUES (?, ?, ?, ?)", map, endpoint, order, link.id());
                    Jdbc.update(connection, "MERGE INTO source_link_endpoint_history VALUES (?, ?, ?, ?)", map, endpoint, order, link.id());
                }
            }
            case Approach(var id, var destination, var point) ->
                Jdbc.update(connection, "MERGE INTO source_approach_destination_history VALUES (?, ?, ?, ?)", map, destination, order, id);
            default -> {}
        }
    }

    private static final class Plan {
        private final Connection connection;
        private final UUID map;
        private final Map<Key, Value> changes;
        private final Map<Key, Value> originals = new HashMap<>();
        private final Map<UUID, Identity> identities = new HashMap<>();
        private final HashSet<Key> coverage = new HashSet<>();
        private final List<UUID> created = new java.util.ArrayList<>();

        private Plan(Connection connection, UUID map, Map<Key, Value> changes) {
            this.connection = connection;
            this.map = map;
            this.changes = changes;
        }

        private Value current(Key key) throws SQLException {
            if (!originals.containsKey(key)) {
                originals.put(key, SourceView.value(connection, SourceTable.of(key.kind()), map, key.id(), null));
            }
            return originals.get(key);
        }

        private Value effective(Key key) throws SQLException {
            return changes.containsKey(key) ? changes.get(key) : current(key);
        }

        private Identity identity(UUID id) throws SQLException {
            if (!identities.containsKey(id)) {
                var stored = Jdbc.one(connection, "SELECT object_kind, identity_order FROM source_identity WHERE map_id = ? AND object_id = ?",
                    row -> new Identity(Kind.valueOf(row.getString(1)), row.getLong(2)), map, id);
                if (stored != null) identities.put(id, stored);
            }
            return identities.get(id);
        }

        private void checkIdentity(Key key) throws SQLException, InvalidEdit {
            Kind kind = key.kind() == Kind.POLICY ? Kind.DESTINATION : key.kind();
            var prior = identity(key.id());
            if (prior != null && prior.kind() != kind) throw new InvalidEdit();
        }

        private void requireIdentity(Kind kind, UUID id) throws SQLException, InvalidEdit {
            var known = identity(id);
            if (known == null ? changes.get(new Key(kind, id)) == null : known.kind() != kind) throw new InvalidEdit();
        }

        private void validate(int allowance) throws SQLException, InvalidEdit {
            var newKinds = new HashMap<UUID, Kind>();
            for (var key : changes.keySet()) {
                if (key.kind() == Kind.POLICY) continue;
                if (newKinds.putIfAbsent(key.id(), key.kind()) != null) throw new InvalidEdit();
            }

            expandPointChanges(allowance);

            var pairs = new HashSet<Pair>();
            for (var value : changes.values()) {
                if (value instanceof Link(var link)) {
                    requireLinkGeometry(link);
                    var fields = SourceTable.fields(value);
                    unique(pairs, new Pair(Kind.LINK, (UUID) fields[3], (UUID) fields[4]), "first_id", "second_id");
                } else if (value instanceof Approach(var id, var destination, var point)) {
                    requireIdentity(Kind.DESTINATION, destination);
                    requireIdentity(Kind.POINT, point);
                    unique(pairs, new Pair(Kind.APPROACH, destination, point), "destination_id", "point_id");
                } else if (value instanceof Policy(var destination, var configuration)) {
                    requireIdentity(Kind.DESTINATION, destination);
                }
            }
        }

        private void expandPointChanges(int allowance) throws SQLException, InvalidEdit {
            long remaining = allowance;
            for (var key : List.copyOf(changes.keySet())) {
                if (key.kind() != Kind.POINT || current(key) == null
                        || java.util.Objects.equals(current(key), changes.get(key))) continue;
                var incident = Jdbc.rows(connection, """
                    SELECT object_id FROM source_link_endpoint_current WHERE map_id = ? AND endpoint_id = ?
                    ORDER BY map_id, endpoint_id, identity_order FETCH FIRST ? ROWS ONLY
                    """, row -> new Key(Kind.LINK, row.getObject(1, UUID.class)), map, key.id(), remaining + 1);
                if (incident.size() > remaining) throw new EditAllowanceExceeded();
                remaining -= incident.size();

                for (var link : incident) {
                    coverage.add(link);
                    if (changes.containsKey(link)) continue;
                    if (changes.get(key) == null) {
                        current(link);
                        changes.put(link, null);
                        if (changes.size() > allowance) throw new EditAllowanceExceeded();
                    } else if (effective(link) instanceof Link(var stored)) {
                        requireLinkGeometry(stored);
                    }
                }
            }
        }

        private void requireLinkGeometry(net.methanium.veiled.map.navigation.PathLink link) throws SQLException, InvalidEdit {
            if (!(effective(new Key(Kind.POINT, link.fromId())) instanceof Point(var from))
                    || !(effective(new Key(Kind.POINT, link.toId())) instanceof Point(var to))
                    || sameCoordinates(from, to)) throw new InvalidEdit();
        }

        private static boolean sameCoordinates(PathPoint from, PathPoint to) {
            return from.x() == to.x() && from.y() == to.y() && from.z() == to.z();
        }

        private void unique(HashSet<Pair> pairs, Pair pair, String firstColumn, String secondColumn) throws SQLException, InvalidEdit {
            if (!pairs.add(pair)) throw new InvalidEdit();
            var existing = Jdbc.one(connection, "SELECT object_id FROM " + SourceTable.of(pair.kind()).current
                + " WHERE map_id = ? AND " + firstColumn + " = ? AND " + secondColumn + " = ?",
                row -> new Key(pair.kind(), row.getObject(1, UUID.class)), map, pair.first(), pair.second());
            if (existing != null && !changes.containsKey(existing)) throw new InvalidEdit();
        }
    }

    private SourceEdits() {}
}
