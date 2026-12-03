package net.methanium.veiled.infrastructure.persistence.h2;

import static net.methanium.veiled.map.persistence.PathSourceRepository.*;

import java.io.DataOutputStream;
import java.io.IOException;
import java.io.OutputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Path;
import java.security.DigestOutputStream;
import java.security.MessageDigest;
import java.sql.Connection;
import java.sql.SQLException;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.HexFormat;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import net.methanium.veiled.hosting.catalogue.archive.PackageHashes;
import net.methanium.veiled.infrastructure.world.storage.DurableFiles;
import net.methanium.veiled.infrastructure.world.storage.IoCancellation;
import net.methanium.veiled.infrastructure.world.storage.IoProgress;
import net.methanium.veiled.map.model.MapDefinition;
import net.methanium.veiled.map.navigation.PathPoint;
import net.methanium.veiled.map.persistence.AuthoredNavigation;
import net.methanium.veiled.map.persistence.AuthoredNavigation.*;
import net.methanium.veiled.map.persistence.LegacySourceReader;
import net.methanium.veiled.map.persistence.MapSaveTransaction.NativeCheckpoint;
import net.methanium.veiled.map.persistence.PathSourceScan;

final class SourceEdits {
    record Command(Operation edit, List<Change> changes, byte[] fingerprint) {
        Receipts.Key key() {
            return new Receipts.Key(edit.expected(), edit.operationId(), edit.actorId(), fingerprint);
        }
    }
    record Head(long ordinal, long nextIdentityOrder) {}
    record Key(Kind kind, UUID id) {}
    private record Identity(Kind kind, long order) {}
    private record Pair(Kind kind, UUID first, UUID second) {}

    static final class InvalidEdit extends Exception {}

    static Command prepare(Operation edit, int maxChanges) {
        if (maxChanges < 1) throw new IllegalArgumentException("Invalid edit allowance");
        if (edit instanceof Edit rows && rows.changes().size() > maxChanges) throw new EditAllowanceExceeded();
        var changes = switch (edit) {
            case Edit rows -> rows.changes().stream().sorted(Comparator.comparing(Change::kind).thenComparing(Change::id)).toList();
            case CorridorCommand corridor -> CorridorCommands.prepare(corridor.action(), maxChanges);
            case PathCommand ignored -> List.<Change>of();
        };
        var digest = PackageHashes.sha256Digest();
        try (var bytes = new DataOutputStream(new DigestOutputStream(OutputStream.nullOutputStream(), digest))) {
            boolean authored = changes.stream().anyMatch(change -> change.kind().authoredNavigation());
            bytes.writeUTF(switch (edit) {
                case PathCommand ignored -> "veiled:path-authoring:v1";
                case CorridorCommand ignored -> "veiled:path-corridor-authoring:v1";
                case Edit ignored -> authored ? "veiled:path-source-edit:v2" : "veiled:path-source-edit:v1";
            });
            uuid(bytes, edit.expected().mapId());
            bytes.writeLong(edit.expected().ordinal());
            uuid(bytes, edit.actorId());
            switch (edit) {
                case PathCommand path -> PathCommands.fingerprint(bytes, path.action());
                case CorridorCommand corridor -> CorridorCommands.fingerprint(bytes, corridor.action(), changes);
                case Edit ignored -> bytes.writeInt(changes.size());
            }
            for (var change : changes) {
                fingerprintChange(bytes, change);
            }
        } catch (IOException impossible) {
            throw new IllegalStateException("Could not fingerprint source edit", impossible);
        }
        return new Command(edit, changes, digest.digest());
    }

    static void fingerprintChange(DataOutputStream bytes, Change change) throws IOException {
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

    static Outcome write(Connection connection, Command command, int allowance) throws SQLException {
        int version = Jdbc.one(connection, "SELECT schema_version FROM veiled_schema", row -> row.getInt(1));
        return write(connection, command, allowance, version >= 2);
    }

    static Outcome write(Connection connection, Command command, int allowance, boolean authoredSchema) throws SQLException {
        var edit = command.edit();
        UUID map = edit.expected().mapId();
        var head = lock(connection, map);
        var receiptKey = command.key();
        var prior = Receipts.replay(connection, receiptKey);
        if (prior != null) return prior;
        if (MapRetirements.contains(connection, map) || head.ordinal() != edit.expected().ordinal()) {
            return Receipts.record(connection, receiptKey, OutcomeKind.HEAD_CONFLICT, head.ordinal(), null);
        }

        var changes = new LinkedHashMap<Key, Value>();
        var plan = new Plan(connection, map, changes);
        AuthoredSourceChanges authored = null;
        try {
            var requested = switch (edit) {
                case PathCommand path -> PathCommands.resolve(connection, map, path.action(), allowance, authoredSchema);
                case CorridorCommand corridor -> {
                    if (!authoredSchema) throw new InvalidEdit();
                    yield CorridorCommands.resolve(connection, map, corridor.action(), command.changes(), allowance);
                }
                case Edit ignored -> command.changes();
            };
            if (requested.size() > allowance) throw new EditAllowanceExceeded();
            for (var change : requested) {
                if (!authoredSchema && change.kind().authoredNavigation()) throw new InvalidEdit();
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
            if (authoredSchema && (requested.stream().anyMatch(change -> change.kind().authoredNavigation())
                    || plan.current(new Key(Kind.ROUTING, map)) != null)) {
                authored = new AuthoredSourceChanges(plan, allowance);
            }
            plan.validate(allowance, authored);
        } catch (InvalidEdit | IllegalArgumentException failure) {
            return Receipts.record(connection, receiptKey, OutcomeKind.INVALID_EDIT, head.ordinal(), null);
        }

        for (var key : changes.keySet()) plan.identity(key.id());
        changes.entrySet().removeIf(entry -> java.util.Objects.equals(entry.getValue(), plan.originals.get(entry.getKey())));
        if (changes.isEmpty()) return Receipts.record(connection, receiptKey, OutcomeKind.APPLIED, head.ordinal(), head.ordinal());

        long ordinal = Math.incrementExact(head.ordinal());
        long nextOrder = head.nextIdentityOrder();
        for (var key : changes.keySet()) {
            if (key.kind() != Kind.POLICY && !plan.identities.containsKey(key.id())) {
                plan.identities.put(key.id(), new Identity(key.kind(), nextOrder));
                plan.created.add(key.id());
                nextOrder = Math.incrementExact(nextOrder);
            }
        }
        Jdbc.update(connection, """
            INSERT INTO source_revision (map_id, ordinal, parent_ordinal, identity_high_water, mutation_digest, retained)
            VALUES (?, ?, ?, ?, ?, TRUE)
            """, map, ordinal, head.ordinal(), nextOrder - 1, command.fingerprint());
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

        if (authored != null) authored.index(ordinal);
        Jdbc.update(connection, "UPDATE map_catalog SET draft_ordinal = ?, next_identity_order = ? WHERE map_id = ?",
            ordinal, nextOrder, map);
        return Receipts.record(connection, receiptKey, OutcomeKind.APPLIED, head.ordinal(), ordinal);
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
            case AuthoredNavigation.Row row -> {
                visitAuthoredOwners(row, (table, column, owner) ->
                    Jdbc.update(connection, "MERGE INTO source_authored_owner_history VALUES (?, ?, ?, ?, ?, ?)",
                        map, row.kind().name(), column, owner, order, row.id()));
                if (row instanceof Control control) {
                    Jdbc.update(connection, "MERGE INTO source_control_sequence_history VALUES (?, ?, ?, ?, ?)",
                        map, control.corridorId(), control.sequence(), order, control.id());
                }
            }
            default -> {}
        }
    }

    interface AuthoredOwnerConsumer<E extends Exception> {
        void accept(SourceTable table, String column, UUID owner) throws E;
    }

    static <E extends Exception> void visitAuthoredOwners(Row row, AuthoredOwnerConsumer<E> visitor) throws E {
        var table = SourceTable.of(row.kind());
        var columns = table.owners();
        var owners = table.ownerIds(row);
        for (int i = 0; i < columns.size(); i++) {
            visitor.accept(table, columns.get(i), owners.get(i));
        }
    }

    static final class Plan {
        final Connection connection;
        final UUID map;
        final Map<Key, Value> changes;
        private final Map<Key, Value> originals = new HashMap<>();
        private final Map<UUID, Identity> identities = new HashMap<>();
        final HashSet<Key> coverage = new HashSet<>();
        private final List<UUID> created = new java.util.ArrayList<>();

        Plan(Connection connection, UUID map, Map<Key, Value> changes) {
            this.connection = connection;
            this.map = map;
            this.changes = changes;
        }

        Value current(Key key) throws SQLException {
            if (!originals.containsKey(key)) {
                originals.put(key, SourceView.value(connection, SourceTable.of(key.kind()), map, key.id(), null));
            }
            return originals.get(key);
        }

        Value effective(Key key) throws SQLException {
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

        private void validate(int allowance, AuthoredSourceChanges authored) throws SQLException, InvalidEdit {
            var newKinds = new HashMap<UUID, Kind>();
            for (var key : changes.keySet()) {
                if (key.kind() == Kind.POLICY) continue;
                if (newKinds.putIfAbsent(key.id(), key.kind()) != null) throw new InvalidEdit();
            }

            expandPointChanges(allowance);
            if (authored != null) authored.validate();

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

    static final class Receipts {
        record Key(Revision expected, UUID operation, UUID actor, byte[] digest) {
            Key {
                digest = digest.clone();
            }

            @Override public byte[] digest() { return digest.clone(); }
        }

        static Outcome replay(Connection connection, Key key) throws SQLException {
            UUID map = key.expected().mapId();
            return Jdbc.one(connection, "SELECT * FROM map_operation WHERE map_id = ? AND operation_id = ?", row -> {
                if (!key.actor().equals(row.getObject("actor_id", UUID.class))
                        || !MessageDigest.isEqual(key.digest(), row.getBytes("payload_digest"))) {
                    throw new OperationIdConflict(key.operation());
                }
                return outcome(map, OutcomeKind.valueOf(row.getString("outcome_kind")),
                    row.getLong("observed_ordinal"), row.getObject("committed_ordinal", Long.class));
            }, map, key.operation());
        }

        static Outcome record(Connection connection, Key key, OutcomeKind kind, long observed, Long committed) throws SQLException {
            UUID map = key.expected().mapId();
            Jdbc.update(connection, "INSERT INTO map_operation VALUES (?, ?, ?, ?, ?, ?, ?)",
                map, key.operation(), key.actor(), key.digest(), kind.name(), observed, committed);
            return outcome(map, kind, observed, committed);
        }

        private static Outcome outcome(UUID map, OutcomeKind kind, long observed, Long committed) {
            return new Outcome(kind, new Revision(map, observed),
                Optional.ofNullable(committed).map(ordinal -> new Revision(map, ordinal)));
        }

        private Receipts() {}
    }

    static final class PreparedDraftCheckpoint implements AutoCloseable {
        static final int PAGE_ROWS = 256;
        private static final SourceTable DESTINATION = SourceTable.DESTINATION;

        private record Row(String sortKey, UUID id, Destination destination) {}
        private record Identity(Kind kind, long order) {}

        private final Connection index;
        private final MapDefinition definition;
        private final MapDefinition retainedDraft;
        private final NativeCheckpoint evidence;
        private final long changes;
        private final IoCancellation cancellation;

        private PreparedDraftCheckpoint(Connection index, MapDefinition definition, MapDefinition retainedDraft,
                NativeCheckpoint evidence, long changes,
                IoCancellation cancellation) {
            this.index = index;
            this.definition = definition;
            this.retainedDraft = retainedDraft;
            this.evidence = evidence;
            this.changes = changes;
            this.cancellation = cancellation;
        }

        static PreparedDraftCheckpoint prepare(H2SourceDatabase database, Path directory, MapDefinition definition,
                MapDefinition retainedDraft, View source,
                UUID operation, UUID actor, IoCancellation cancellation) throws SQLException, IOException {
            Connection index = database.draftCheckpointIndex(directory);
            try {
                try (var statement = index.createStatement()) {
                    statement.execute("CREATE CACHED TABLE delta (sort_key VARCHAR(32) PRIMARY KEY, object_id UUID NOT NULL, "
                        + DESTINATION.payloadColumns() + ")");
                }
                Revision expected = source.revision();
                LegacySourceReader.visitDestinations(definition, destination -> {
                    cancellation.check();
                    put(index, destination);
                });
                var sourceAllowance = new Allowance(PAGE_ROWS, PAGE_ROWS * DESTINATION.decodedBytes, PAGE_ROWS * 2);
                var previous = new PathSourceScan<>(expected, source::destinations, sourceAllowance);
                while (!previous.exhausted()) {
                    cancellation.check();
                    for (var destination : previous.nextPage()) comparePrevious(index, destination);
                }

                long changes = Jdbc.one(index, "SELECT COUNT(*) FROM delta", row -> row.getLong(1));
                String metadata = NamedMapDrafts.checkpointIdentity(database, expected.mapId(), definition, retainedDraft);
                String digest = fingerprint(index, metadata, expected, actor, changes, cancellation);
                try (var statement = index.createStatement()) {
                    statement.execute("CHECKPOINT SYNC");
                }
                DurableFiles.forceDirectory(directory);
                DurableFiles.forceDirectory(directory.getParent());
                var evidence = new NativeCheckpoint(expected, operation, actor, definition.revision(), digest,
                    directory.getFileName().toString());
                return new PreparedDraftCheckpoint(index, definition, retainedDraft, evidence, changes, cancellation);
            } catch (SQLException | IOException | RuntimeException | Error failure) {
                try {
                    index.close();
                } catch (SQLException cleanup) {
                    failure.addSuppressed(cleanup);
                }
                throw failure;
            }
        }

        private static void put(Connection index, Destination destination) throws SQLException {
            var fields = SourceTable.fields(destination);
            var values = new Object[fields.length + 2];
            values[0] = sortKey(destination.id());
            values[1] = destination.id();
            System.arraycopy(fields, 0, values, 2, fields.length);
            Jdbc.update(index, "INSERT INTO delta VALUES (" + "?,".repeat(values.length - 1) + "?)", values);
        }

        private static void comparePrevious(Connection index, Destination previous) throws SQLException {
            var sortKey = sortKey(previous.id());
            var desired = Jdbc.one(index, "SELECT * FROM delta WHERE sort_key = ?",
                row -> (Destination) DESTINATION.decode(row), sortKey);
            if (desired == null) {
                Jdbc.update(index, "INSERT INTO delta (sort_key, object_id) VALUES (?, ?)", sortKey, previous.id());
            } else if (desired.equals(previous)) {
                Jdbc.update(index, "DELETE FROM delta WHERE sort_key = ?", sortKey);
            }
        }

        private static String sortKey(UUID id) {
            var hex = HexFormat.of();
            return hex.toHexDigits(id.getMostSignificantBits() ^ Long.MIN_VALUE)
                + hex.toHexDigits(id.getLeastSignificantBits() ^ Long.MIN_VALUE);
        }

        private static void visit(Connection index, JdbcRowVisitor visitor, IoCancellation cancellation) throws SQLException, IOException {
            String after = "";
            while (true) {
                cancellation.check();
                var page = Jdbc.rows(index, "SELECT * FROM delta WHERE sort_key > ? ORDER BY sort_key FETCH FIRST ? ROWS ONLY",
                    row -> new Row(row.getString("sort_key"), row.getObject("object_id", UUID.class),
                        row.getString("destination_kind") == null ? null : (Destination) DESTINATION.decode(row)), after, PAGE_ROWS);
                if (page.isEmpty()) return;
                for (var row : page) visitor.accept(row);
                after = page.getLast().sortKey();
            }
        }

        @FunctionalInterface
        private interface JdbcRowVisitor {
            void accept(Row row) throws SQLException, IOException;
        }

        private static String fingerprint(Connection index, String metadata, Revision expected, UUID actor, long changes,
                IoCancellation cancellation) throws SQLException, IOException {
            var digest = PackageHashes.sha256Digest();
            try (var bytes = new DataOutputStream(new DigestOutputStream(OutputStream.nullOutputStream(), digest))) {
                bytes.writeUTF("veiled:native-draft-checkpoint:v1");
                uuid(bytes, expected.mapId());
                bytes.writeLong(expected.ordinal());
                uuid(bytes, actor);
                var encoded = metadata.getBytes(StandardCharsets.UTF_8);
                bytes.writeInt(encoded.length);
                bytes.write(encoded);
                bytes.writeLong(changes);
                visit(index, row -> fingerprintChange(bytes, row.destination() == null
                    ? new Delete(Kind.DESTINATION, row.id()) : new Put(row.destination())), cancellation);
            }
            return HexFormat.of().formatHex(digest.digest());
        }

        NativeCheckpoint evidence() { return evidence; }

        Outcome write(Connection tx) throws SQLException {
            var key = key(evidence);
            var map = key.expected().mapId();
            var head = lock(tx, map);
            var replay = Receipts.replay(tx, key);
            if (replay != null) return replay;
            if (MapRetirements.contains(tx, map) || head.ordinal() != key.expected().ordinal()) {
                return Receipts.record(tx, key, OutcomeKind.HEAD_CONFLICT, head.ordinal(), null);
            }

            long ordinal = head.ordinal();
            try {
                cancellation.check();
                if (changes != 0) ordinal = writeDestinations(tx, key, head);
                NamedMapDrafts.register(tx, definition.id(), map);
                NamedMapDrafts.checkpoint(tx, map, definition, retainedDraft);
                cancellation.check();
            } catch (InvalidDestination rejected) {
                return Receipts.record(tx, key, OutcomeKind.INVALID_EDIT, head.ordinal(), null);
            } catch (IOException failure) {
                throw new SQLException("Could not read the draft checkpoint index", failure);
            }
            return Receipts.record(tx, key, OutcomeKind.APPLIED, head.ordinal(), ordinal);
        }

        private long writeDestinations(Connection tx, Receipts.Key key, Head head)
                throws SQLException, IOException {
            UUID map = key.expected().mapId();
            long ordinal = Math.incrementExact(head.ordinal());
            var next = new long[]{head.nextIdentityOrder()};
            var schema = Jdbc.one(tx, "SELECT schema_version FROM veiled_schema", row -> row.getInt(1));
            boolean authored = schema >= 2 && SourceView.value(tx, SourceTable.ROUTING, map, map, null) != null;
            visit(index, row -> {
                var identity = identity(tx, map, row.id());
                if (identity != null && identity.kind() != Kind.DESTINATION
                        || row.destination() == null && (identity == null || SourceView.value(tx, DESTINATION, map, row.id(), null) == null)) {
                    throw new InvalidDestination();
                }
                if (authored) validateAuthoredDestination(tx, map, row);
                if (identity == null) next[0] = Math.incrementExact(next[0]);
            }, cancellation);
            long highWater = next[0] - 1;
            Jdbc.update(tx, """
                INSERT INTO source_revision (map_id, ordinal, parent_ordinal, identity_high_water, mutation_digest, retained)
                VALUES (?, ?, ?, ?, ?, TRUE)
                """, map, ordinal, head.ordinal(), highWater, key.digest());

            next[0] = head.nextIdentityOrder();
            visit(index, row -> {
                var identity = identity(tx, map, row.id());
                long order = identity == null ? next[0]++ : identity.order();
                if (identity == null) Jdbc.update(tx, "INSERT INTO source_identity VALUES (?, ?, ?, ?, ?)",
                    map, row.id(), Kind.DESTINATION.name(), order, ordinal);
                Jdbc.update(tx, "DELETE FROM source_destination_current WHERE map_id = ? AND object_id = ?", map, row.id());
                DESTINATION.append(tx, map, row.id(), order, ordinal, row.destination());
                cancellation.advance("draft-destinations", IoProgress.Unit.ENTRIES, 1);
            }, cancellation);
            Jdbc.update(tx, "UPDATE map_catalog SET draft_ordinal = ?, next_identity_order = ? WHERE map_id = ?",
                ordinal, next[0], map);
            return ordinal;
        }

        private static void validateAuthoredDestination(Connection tx, UUID map, Row row)
                throws SQLException, InvalidDestination {
            var key = new SourceEdits.Key(Kind.DESTINATION, row.id());
            var changes = new LinkedHashMap<SourceEdits.Key, Value>();
            changes.put(key, row.destination());
            var plan = new Plan(tx, map, changes);
            try {
                new AuthoredSourceChanges(plan, Integer.MAX_VALUE).validate();
                if (changes.size() != 1) throw new InvalidDestination();
            } catch (InvalidEdit | IllegalArgumentException rejected) {
                throw new InvalidDestination();
            }
        }

        private static Identity identity(Connection tx, UUID map, UUID id) throws SQLException {
            return Jdbc.one(tx, "SELECT object_kind, identity_order FROM source_identity WHERE map_id = ? AND object_id = ?",
                row -> new Identity(Kind.valueOf(row.getString(1)), row.getLong(2)), map, id);
        }

        static Receipts.Key key(NativeCheckpoint evidence) {
            return new Receipts.Key(evidence.expected(), evidence.operation(), evidence.actor(),
                HexFormat.of().parseHex(evidence.digest()));
        }

        private static final class InvalidDestination extends IOException {}

        @Override public void close() throws SQLException { index.close(); }
    }

    private SourceEdits() {}
}
