package net.methanium.veiled.infrastructure.persistence.h2;

import static net.methanium.veiled.map.persistence.PathSourceRepository.*;

import java.sql.Connection;
import java.sql.SQLException;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ConcurrentHashMap;
import net.methanium.veiled.map.navigation.NavigationRoutingPolicy;
import net.methanium.veiled.map.persistence.AuthoredNavigation;
import net.methanium.veiled.map.persistence.AuthoredNavigation.RoutingSettings;
import net.methanium.veiled.map.persistence.PathSourceRepository;

public final class H2PathSourceRepository implements PathSourceRepository {
    private final H2SourceDatabase database;
    private final Map<Revision, Integer> pins = new ConcurrentHashMap<>();
    private CompletableFuture<Void> pinsDrained;

    H2PathSourceRepository(H2SourceDatabase database) { this.database = database; }

    @Override
    public Revision createMap(UUID mapId) {
        Objects.requireNonNull(mapId);
        return Jdbc.sourceCall(() -> transaction(connection -> insertMap(connection, mapId)));
    }

    @Override
    public Revision createAuthoredMap(UUID mapId, UUID operationId, UUID actorId) {
        if (database.sourceSchemaVersion() < 2) throw new RepositoryFailure("Authored navigation requires source schema 2");
        Objects.requireNonNull(mapId);
        var edit = new Edit(new Revision(mapId, 0), operationId, actorId,
            java.util.List.of(new Put(new RoutingSettings(mapId, NavigationRoutingPolicy.AUTHORED_REQUIRED,
                AuthoredNavigation.SEMANTIC_FORMAT))));
        var command = SourceEdits.prepare(edit, 1);
        return Jdbc.sourceCall(() -> transaction(connection -> {
            var replay = SourceEdits.Receipts.replay(connection, command.key());
            if (replay != null) return replay.committed().orElseThrow();
            insertMap(connection, mapId);
            return SourceEdits.write(connection, command, 1, true).committed().orElseThrow();
        }));
    }

    void ensureImportMap(UUID mapId) throws SQLException {
        transaction(connection -> {
            if (Jdbc.one(connection, "SELECT map_id FROM map_catalog WHERE map_id = ?",
                    row -> row.getObject(1, UUID.class), mapId) == null) {
                insertMap(connection, mapId);
            }
            return null;
        });
    }

    static Revision insertMap(Connection connection, UUID mapId) throws SQLException {
        Jdbc.update(connection, "INSERT INTO map_catalog VALUES (?, 0, 0)", mapId);
        Jdbc.update(connection, """
            INSERT INTO source_revision (map_id, ordinal, parent_ordinal, identity_high_water, mutation_digest, retained)
            VALUES (?, 0, NULL, -1, ?, TRUE)
            """, mapId, new byte[32]);
        return new Revision(mapId, 0);
    }

    @Override
    public Revision draftHead(UUID mapId) {
        return Jdbc.sourceCall(() -> database.read(connection -> head(connection, mapId)));
    }

    static Revision head(Connection connection, UUID map) throws SQLException {
        Long ordinal = Jdbc.one(connection, "SELECT draft_ordinal FROM map_catalog WHERE map_id = ?", row -> row.getLong(1), map);
        if (ordinal == null) throw new SQLException("Unknown source map " + map);
        return new Revision(map, ordinal);
    }

    @Override
    public synchronized View current(Revision expected) {
        Objects.requireNonNull(expected);
        if (pinsDrained != null) throw new RepositoryFailure("Source reader admission is closed");
        pins.merge(expected, 1, Math::addExact);
        return new SourceView(database, expected, null, () -> releasePin(expected));
    }

    @Override
    public synchronized View pin(Revision revision) {
        if (pinsDrained != null) throw new RepositoryFailure("Source reader admission is closed");
        long highWater = Jdbc.sourceCall(() -> database.read(connection -> {
            Long order = Jdbc.one(connection, "SELECT identity_high_water FROM source_revision WHERE map_id = ? AND ordinal = ? AND retained",
                row -> row.getLong(1), revision.mapId(), revision.ordinal());
            if (order == null) throw new SQLException("Source revision is unavailable " + revision);
            return order;
        }));
        pins.merge(revision, 1, Math::addExact);
        return new SourceView(database, revision, highWater, () -> releasePin(revision));
    }

    boolean pinned(Revision revision) { return pins.containsKey(revision); }

    private void releasePin(Revision revision) {
        CompletableFuture<Void> settled;
        synchronized (this) {
            pins.computeIfPresent(revision, (ignored, count) -> count == 1 ? null : count - 1);
            settled = pins.isEmpty() ? pinsDrained : null;
        }
        if (settled != null) settled.complete(null);
    }

    synchronized CompletableFuture<Void> drainPins() {
        if (pinsDrained == null) pinsDrained = pins.isEmpty() ? CompletableFuture.completedFuture(null) : new CompletableFuture<>();
        return pinsDrained;
    }

    public enum RetentionKind { PUBLISHED, RECOVERY, UNDO, EXPORT }

    public void retain(Revision revision, RetentionKind kind, UUID rootId) throws SQLException {
        transaction(connection -> {
            SourceEdits.lock(connection, revision.mapId());
            var retained = Jdbc.one(connection, "SELECT retained FROM source_revision WHERE map_id = ? AND ordinal = ?",
                row -> row.getBoolean(1), revision.mapId(), revision.ordinal());
            if (!Boolean.TRUE.equals(retained)) throw new SQLException("Source revision is unavailable " + revision);
            Jdbc.update(connection, "MERGE INTO source_retention_root VALUES (?, ?, ?, ?)",
                revision.mapId(), kind.name(), rootId, revision.ordinal());
            return null;
        });
    }

    public boolean release(UUID map, RetentionKind kind, UUID rootId) throws SQLException {
        return transaction(connection -> {
            SourceEdits.lock(connection, map);
            return Jdbc.update(connection, "DELETE FROM source_retention_root WHERE map_id = ? AND root_kind = ? AND root_id = ?",
                map, kind.name(), rootId) != 0;
        });
    }

    public synchronized boolean retire(Revision revision) throws SQLException {
        if (pins.containsKey(revision)) return false;
        return transaction(connection -> {
            var locked = SourceEdits.lock(connection, revision.mapId());
            if (locked.ordinal() == revision.ordinal()) return false;
            return Jdbc.update(connection, """
                UPDATE source_revision SET retained = FALSE WHERE map_id = ? AND ordinal = ? AND retained
                    AND NOT EXISTS (SELECT 1 FROM source_retention_root WHERE map_id = ? AND ordinal = ?)
                """, revision.mapId(), revision.ordinal(), revision.mapId(), revision.ordinal()) != 0;
        });
    }

    public record VersionCursor(long order, long ordinal) {
        public static final VersionCursor START = new VersionCursor(-1, -1);

        public VersionCursor {
            if (order < -1 || ordinal < -1) throw new IllegalArgumentException("Invalid version cursor");
        }
    }

    public record CompactionPage(VersionCursor scannedThrough, int removed, boolean exhausted) {}

    public CompactionPage compact(UUID map, Kind kind, VersionCursor after, int limit) throws SQLException {
        if (limit < 1) throw new IllegalArgumentException("Invalid compaction allowance");
        var table = SourceTable.of(kind);
        if (!database.sourceTables().contains(table)) return new CompactionPage(after, 0, true);
        String seek = table.history + " USE INDEX (" + table.versionOrder + ")";
        return transaction(connection -> {
            SourceEdits.lock(connection, map);
            Jdbc.Read<VersionCursor> key = row -> new VersionCursor(row.getLong(1), row.getLong(2));
            var candidates = Jdbc.rows(connection, """
                SELECT identity_order, ordinal FROM %s
                WHERE map_id = ? AND identity_order = ? AND ordinal > ?
                ORDER BY ordinal FETCH FIRST ? ROWS ONLY
                """.formatted(seek), key, map, after.order(), after.ordinal(), limit);
            if (candidates.size() < limit) {
                candidates.addAll(Jdbc.rows(connection, """
                    SELECT identity_order, ordinal FROM %s
                    WHERE map_id = ? AND identity_order > ?
                    ORDER BY identity_order, ordinal FETCH FIRST ? ROWS ONLY
                    """.formatted(seek), key, map, after.order(), limit - candidates.size()));
            }
            int removed = 0;
            for (var candidate : candidates) {
                Long successor = Jdbc.one(connection, """
                    SELECT ordinal FROM %s WHERE map_id = ? AND identity_order = ? AND ordinal > ?
                    ORDER BY ordinal FETCH FIRST ROW ONLY
                    """.formatted(seek), row -> row.getLong(1), map, candidate.order(), candidate.ordinal());
                String retained = """
                    SELECT ordinal FROM source_revision USE INDEX (source_retained_revision)
                    WHERE map_id = ? AND retained = TRUE AND ordinal >= ?
                    """ + (successor == null ? "" : " AND ordinal < ?") + " FETCH FIRST ROW ONLY";
                Long needed = successor == null
                    ? Jdbc.one(connection, retained, row -> row.getLong(1), map, candidate.ordinal())
                    : Jdbc.one(connection, retained, row -> row.getLong(1), map, candidate.ordinal(), successor);
                if (needed == null) {
                    removed += Jdbc.update(connection, "DELETE FROM " + table.history + " WHERE map_id = ? AND identity_order = ? AND ordinal = ?",
                        map, candidate.order(), candidate.ordinal());
                }
            }
            return new CompactionPage(candidates.isEmpty() ? after : candidates.getLast(), removed, candidates.size() < limit);
        });
    }

    @Override
    public Attempt edit(Operation edit, int maxChanges) {
        var command = SourceEdits.prepare(edit, maxChanges);
        return Jdbc.sourceCall(() -> {
            Connection connection = database.acquire(false);
            try {
                return commitEdit(connection, command, maxChanges, database.sourceSchemaVersion() >= 2);
            } finally {
                database.release(false);
            }
        });
    }

    static Attempt commitEdit(Connection connection, SourceEdits.Command command, int maxChanges) throws SQLException {
        int version = Jdbc.one(connection, "SELECT schema_version FROM veiled_schema", row -> row.getInt(1));
        return commitEdit(connection, command, maxChanges, version >= 2);
    }

    private static Attempt commitEdit(Connection connection, SourceEdits.Command command, int maxChanges, boolean authoredSchema)
            throws SQLException {
        var settlement = H2Transactions.settle(connection, tx -> SourceEdits.write(tx, command, maxChanges, authoredSchema));
        if (settlement.uncertainty() != null) return new Uncertain(command.edit().operationId(), settlement.uncertainty());
        return new Confirmed(settlement.outcome(), settlement.cleanupFailure());
    }

    @Override
    public Optional<Outcome> outcome(Operation edit) {
        var command = SourceEdits.prepare(edit, Integer.MAX_VALUE);
        return Jdbc.sourceCall(() -> {
            var connection = database.acquire(true);
            try (connection) {
                return Optional.ofNullable(SourceEdits.Receipts.replay(connection, command.key()));
            } finally {
                database.release(true);
            }
        });
    }

    private <T> T transaction(H2SourceDatabase.Task<T> task) throws SQLException {
        return database.read(connection -> H2Transactions.write(connection, task));
    }
}
