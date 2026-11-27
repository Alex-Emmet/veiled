package net.methanium.veiled.infrastructure.persistence.h2;

import static net.methanium.veiled.infrastructure.persistence.h2.SourceRetentionService.*;

import java.sql.Connection;
import java.sql.SQLException;
import java.time.Duration;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.UUID;
import net.methanium.veiled.map.persistence.PathSourceRepository.Revision;

final class SourceRetentionRepository {
    private final H2SourceDatabase database;
    private long deadline;

    SourceRetentionRepository(H2SourceDatabase database) { this.database = database; }

    Report observe(Cursor after, int limit, Duration allowance) throws SQLException {
        if (limit < 1 || limit > 64 || allowance.isNegative() || allowance.isZero()
                || allowance.compareTo(Duration.ofSeconds(1)) > 0) throw new IllegalArgumentException("Invalid observation allowance");
        long started = System.nanoTime();
        deadline = started + allowance.toNanos();
        return database.read(connection -> {
            var result = new ArrayList<Observation>();
            Cursor cursor = after;
            boolean completed = false;
            while (result.size() < limit && System.nanoTime() - started < allowance.toNanos()) {
                Cursor row;
                Observation observation;
                try {
                    row = next(connection, cursor);
                    observation = row == null ? null : classify(connection, row);
                } catch (java.sql.SQLTimeoutException budgetExhausted) {
                    break;
                }
                if (row == null) {
                    if (cursor.phase() == Phase.BLOBS) {
                        cursor = Cursor.START;
                        completed = true;
                        break;
                    }
                    cursor = advance(cursor);
                } else {
                    result.add(observation);
                    cursor = row;
                }
            }
            return new Report(cursor, result, completed, false, System.nanoTime() - started,
                "Observation only; complete root inventory and retention policy are not verified");
        });
    }

    private static Cursor advance(Cursor cursor) {
        if (cursor.phase() == Phase.VALUES && cursor.table() + 1 < SourceTable.values().length)
            return new Cursor(Phase.VALUES, null, -1, -1, null, null, cursor.table() + 1);
        var next = Phase.values()[cursor.phase().ordinal() + 1];
        return new Cursor(next, null, -1, -1, null, null, 0);
    }

    private Cursor next(Connection connection, Cursor after) throws SQLException {
        return switch (after.phase()) {
            case PUBLICATIONS -> one(connection, "SELECT publication_id FROM publication_intent "
                    + (after.publication() == null ? "" : "WHERE publication_id > ? ")
                    + "ORDER BY publication_id FETCH FIRST ROW ONLY",
                row -> new Cursor(Phase.PUBLICATIONS, null, -1, -1, row.getObject(1, UUID.class), null, 0),
                after.publication() == null ? new Object[0] : new Object[]{after.publication()});
            case REVISIONS -> one(connection, "SELECT map_id, ordinal FROM source_revision "
                    + (after.map() == null ? "" : "WHERE (map_id, ordinal) > (?, ?) ")
                    + "ORDER BY map_id, ordinal FETCH FIRST ROW ONLY",
                row -> new Cursor(Phase.REVISIONS, row.getObject(1, UUID.class), row.getLong(2), -1, null, null, 0),
                after.map() == null ? new Object[0] : new Object[]{after.map(), after.ordinal()});
            case VALUES -> {
                var table = SourceTable.values()[after.table()];
                yield one(connection, "SELECT map_id, identity_order, ordinal FROM " + table.history
                        + " USE INDEX (" + table.versionOrder + ") "
                        + (after.map() == null ? "" : "WHERE (map_id, identity_order, ordinal) > (?, ?, ?) ")
                        + "ORDER BY map_id, identity_order, ordinal FETCH FIRST ROW ONLY",
                    row -> new Cursor(Phase.VALUES, row.getObject(1, UUID.class), row.getLong(3), row.getLong(2),
                        null, null, after.table()),
                    after.map() == null ? new Object[0] : new Object[]{after.map(), after.order(), after.ordinal()});
            }
            case BLOBS -> one(connection, "SELECT digest FROM publication_blob "
                    + (after.digest() == null ? "" : "WHERE digest > ? ")
                    + "ORDER BY digest FETCH FIRST ROW ONLY",
                row -> new Cursor(Phase.BLOBS, null, -1, -1, null, java.util.HexFormat.of().formatHex(row.getBytes(1)), 0),
                after.digest() == null ? new Object[0] : new Object[]{java.util.HexFormat.of().parseHex(after.digest())});
        };
    }

    private Observation classify(Connection connection, Cursor cursor) throws SQLException {
        var reasons = new HashSet<String>();
        reasons.add("root_inventory_unverified");
        reasons.add("retention_policy_unselected");
        boolean candidate = false;
        String identity;
        switch (cursor.phase()) {
            case PUBLICATIONS -> {
                identity = cursor.publication().toString();
                record Intent(String state, UUID map) {}
                var intent = one(connection, "SELECT state, map_id FROM publication_intent WHERE publication_id = ?",
                    row -> new Intent(row.getString(1), row.getObject(2, UUID.class)), cursor.publication());
                var state = intent == null ? null : intent.state();
                boolean head = intent != null && exists(connection,
                    "SELECT 1 FROM publication_head WHERE map_id = ? AND publication_id = ?", intent.map(), cursor.publication());
                candidate = "COMMITTED".equals(state) && !head;
                if (head) reasons.add("publication_head");
                if ("PENDING".equals(state)) reasons.add("pending_publication");
                if (exists(connection, "SELECT 1 FROM publication_artifact WHERE publication_id = ? FETCH FIRST ROW ONLY",
                        cursor.publication())) reasons.add("live_payload_references");
                reasons.add("activation_rollback_release_and_reader_owners_unverified");
            }
            case REVISIONS -> {
                identity = cursor.map() + "/" + cursor.ordinal();
                boolean head = exists(connection, "SELECT 1 FROM map_catalog WHERE map_id = ? AND draft_ordinal = ?",
                    cursor.map(), cursor.ordinal());
                if (head) reasons.add("draft_head");
                boolean rooted = exists(connection, "SELECT 1 FROM source_retention_root WHERE map_id = ? AND ordinal = ? FETCH FIRST ROW ONLY",
                    cursor.map(), cursor.ordinal());
                if (rooted) reasons.add("durable_source_root");
                boolean pinned = database.repository().pinned(new Revision(cursor.map(), cursor.ordinal()));
                if (pinned) reasons.add("active_source_reader");
                boolean retired = exists(connection, "SELECT 1 FROM map_storage.retired_map WHERE map_id = ?", cursor.map());
                if (retired) reasons.add("retired_map_recovery");
                candidate = !head && !rooted && !pinned && !retired;
                reasons.add("export_editor_release_and_operation_owners_unverified");
            }
            case VALUES -> {
                identity = SourceTable.values()[cursor.table()].history + "/" + cursor.map() + "/" + cursor.order() + "/" + cursor.ordinal();
                reasons.add("retained_revision_predecessor_coverage_unverified");
            }
            case BLOBS -> {
                identity = cursor.digest();
                reasons.add("independent_blob_collection_and_stream_owners");
            }
            default -> throw new IllegalStateException("Unknown retention phase");
        }
        return new Observation(cursor.phase(), identity, candidate, reasons);
    }

    private boolean exists(Connection connection, String sql, Object... arguments) throws SQLException {
        return one(connection, sql, row -> true, arguments) != null;
    }

    private <T> T one(Connection connection, String sql, Jdbc.Read<T> read, Object... arguments) throws SQLException {
        if (System.nanoTime() >= deadline) throw new java.sql.SQLTimeoutException("Retention observation allowance exhausted");
        try (var statement = Jdbc.prepare(connection, sql, arguments)) {
            statement.setQueryTimeout(1);
            try (var rows = statement.executeQuery()) { return rows.next() ? read.read(rows) : null; }
        }
    }
}
