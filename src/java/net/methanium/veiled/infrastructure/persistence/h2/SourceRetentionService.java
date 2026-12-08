package net.methanium.veiled.infrastructure.persistence.h2;

import java.sql.Connection;
import java.sql.SQLException;
import java.time.Duration;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.HexFormat;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import net.methanium.veiled.map.persistence.PathSourceRepository.Revision;
import net.methanium.veiled.map.publication.PublicationRepository.Digest;

public final class SourceRetentionService {
    public enum RetentionMode { DISABLED, OBSERVE_ONLY }
    public enum Phase { PUBLICATIONS, REVISIONS, VALUES, BLOBS }
    public record Cursor(Phase phase, UUID map, long ordinal, long order, UUID publication, String digest, int table) {
        public static final Cursor START = new Cursor(Phase.PUBLICATIONS, null, -1, -1, null, null, 0);
    }
    public record Observation(Phase phase, String identity, boolean historicalCandidate,
            String candidateReason, Set<String> blockedReasons, Long estimatedReclaimableBytes) {
        public Observation { blockedReasons = Set.copyOf(blockedReasons); }
    }
    public record Report(Cursor next, List<Observation> observations, boolean sweepCompleted, boolean deferred,
            long elapsedNanos, String detail) {
        public Report { observations = List.copyOf(observations); }
    }

    private final ObservationQuery repository;
    private Cursor cursor = Cursor.START;
    private RetentionMode mode = RetentionMode.OBSERVE_ONLY;

    SourceRetentionService(H2SourceDatabase database) { repository = new ObservationQuery(database); }

    public synchronized Report observe() {
        if (mode == RetentionMode.DISABLED) {
            return new Report(cursor, List.of(), false, true, 0, "Retention observation is stopped");
        }
        long started = System.nanoTime();
        try {
            var report = repository.observe(cursor, 32, Duration.ofSeconds(1));
            cursor = report.next();
            return report;
        } catch (SQLException contention) {
            return new Report(cursor, List.of(), false, true, System.nanoTime() - started,
                "Database observation deferred: " + contention.getMessage());
        }
    }

    synchronized void stopAdmission() { mode = RetentionMode.DISABLED; }

    private static final class ObservationQuery {
        private final H2SourceDatabase database;
        private long deadline;

        ObservationQuery(H2SourceDatabase database) { this.database = database; }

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
                    "Observation only. Some retention owners remain unverified");
            });
        }

        private Cursor advance(Cursor cursor) {
            if (cursor.phase() == Phase.VALUES && cursor.table() + 1 < database.sourceTables().size())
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
                case REVISIONS -> one(connection, "SELECT map_id, ordinal FROM source_revision WHERE retained "
                        + (after.map() == null ? "" : "AND (map_id, ordinal) > (?, ?) ")
                        + "ORDER BY map_id, ordinal FETCH FIRST ROW ONLY",
                    row -> new Cursor(Phase.REVISIONS, row.getObject(1, UUID.class), row.getLong(2), -1, null, null, 0),
                    after.map() == null ? new Object[0] : new Object[]{after.map(), after.ordinal()});
                case VALUES -> {
                    var table = database.sourceTables().get(after.table());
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
            String candidateReason = null;
            Long estimatedBytes = null;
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
                    if ("COMMITTED".equals(state) && !head) candidateReason = "committed_non_head_publication";
                    if (head) reasons.add("publication_head");
                    if ("PENDING".equals(state)) reasons.add("pending_publication");
                    if (database.publications().publicationLeased(cursor.publication())) reasons.add("active_publication_lease");
                    if (exists(connection, "SELECT 1 FROM publication_artifact WHERE publication_id = ? FETCH FIRST ROW ONLY",
                            cursor.publication())) reasons.add("live_payload_references");
                    reasons.add("historical_publication_policy_unverified");
                    reasons.add("activation_rollback_release_and_reader_owners_unverified");
                }
                case REVISIONS -> {
                    identity = cursor.map() + "/" + cursor.ordinal();
                    boolean head = exists(connection, "SELECT 1 FROM map_catalog WHERE map_id = ? AND draft_ordinal = ?",
                        cursor.map(), cursor.ordinal());
                    if (head) reasons.add("draft_head");
                    var roots = one(connection, """
                        SELECT root_kind, root_id FROM source_retention_root WHERE map_id = ? AND ordinal = ?
                        ORDER BY root_kind, root_id FETCH FIRST 17 ROWS ONLY
                        """, row -> {
                            var owners = new ArrayList<String>();
                            do {
                                owners.add("source_root:" + row.getString(1) + "/" + row.getObject(2, UUID.class));
                            } while (row.next());
                            return owners;
                        }, cursor.map(), cursor.ordinal());
                    boolean rooted = roots != null;
                    if (rooted) {
                        reasons.add("durable_source_root");
                        reasons.addAll(roots.subList(0, Math.min(16, roots.size())));
                        if (roots.size() > 16) reasons.add("additional_source_roots");
                    }
                    boolean pinned = database.repository().pinned(new Revision(cursor.map(), cursor.ordinal()));
                    if (pinned) reasons.add("active_source_reader");
                    boolean retired = exists(connection, "SELECT 1 FROM map_storage.retired_map WHERE map_id = ?", cursor.map());
                    if (retired) reasons.add("retired_map_recovery");
                    Long recent = one(connection, """
                        SELECT ordinal FROM source_revision WHERE map_id = ? AND retained
                        ORDER BY ordinal DESC OFFSET 9 ROWS FETCH NEXT ROW ONLY
                        """, row -> row.getLong(1), cursor.map());
                    boolean outsideRecent = recent != null && cursor.ordinal() < recent;
                    if (!outsideRecent) reasons.add("last_ten_source_revisions");
                    Boolean oldEnough = database.sourceSchemaVersion() < 4 ? null : one(connection, """
                        SELECT created_at < DATEADD('DAY', -30, CURRENT_TIMESTAMP) FROM source_revision
                        WHERE map_id = ? AND ordinal = ? AND retained
                        """, row -> row.getObject(1, Boolean.class), cursor.map(), cursor.ordinal());
                    if (oldEnough == null) reasons.add("source_revision_age_unavailable");
                    else if (!oldEnough) reasons.add("source_revision_at_most_thirty_days_old");
                    if (outsideRecent && Boolean.TRUE.equals(oldEnough) && !head && !rooted && !pinned && !retired) {
                        candidateReason = "unrooted_revision_outside_observation_window";
                    }
                    reasons.add("export_editor_release_and_operation_owners_unverified");
                }
                case VALUES -> {
                    identity = database.sourceTables().get(cursor.table()).history + "/" + cursor.map() + "/" + cursor.order() + "/" + cursor.ordinal();
                    reasons.add("retained_revision_predecessor_coverage_unverified");
                }
                case BLOBS -> {
                    identity = cursor.digest();
                    record BlobStatus(long bytes, boolean reachable, String state) {}
                    byte[] digest = HexFormat.of().parseHex(identity);
                    var blob = one(connection, "SELECT b.byte_length, " + PublicationBlobReferences.REACHABLE
                        + ", b.collection_state FROM publication_blob b WHERE b.digest = ?",
                        row -> new BlobStatus(row.getLong(1), row.getBoolean(2), row.getString(3)),
                        digest);
                    boolean pinned = database.publications().blobPinned(new Digest(identity));
                    if (pinned) reasons.add("active_blob_pin");
                    if (blob != null) {
                        if (blob.reachable()) {
                            reasons.add("durable_blob_reference");
                            addBlobOwners(connection, digest, reasons);
                        }
                        if (!blob.state().equals("LIVE")) reasons.add("existing_blob_release:" + blob.state());
                        if (!pinned && !blob.reachable() && blob.state().equals("LIVE")) {
                            candidateReason = "unreferenced_live_blob";
                            estimatedBytes = blob.bytes();
                        }
                    }
                }
                default -> throw new IllegalStateException("Unknown retention phase");
            }
            return new Observation(cursor.phase(), identity, candidateReason != null, candidateReason, reasons, estimatedBytes);
        }

        private void addBlobOwners(Connection connection, byte[] digest, Set<String> reasons) throws SQLException {
            addOwners(connection, digest, reasons, "publication_artifact_owner", """
                SELECT publication_id, artifact_kind FROM publication_artifact WHERE blob_digest = ?
                ORDER BY publication_id, artifact_kind
                """);
            addOwners(connection, digest, reasons, "blob_root", """
                SELECT root_kind, root_id FROM publication_blob_root WHERE blob_digest = ?
                ORDER BY root_kind, root_id
                """);
            addOwners(connection, digest, reasons, "photograph_owner", """
                SELECT match_id, photo_id FROM photograph_storage.photograph WHERE blob_digest = ?
                ORDER BY match_id, photo_id
                """);
        }

        private void addOwners(Connection connection, byte[] digest, Set<String> reasons, String kind, String query)
                throws SQLException {
            one(connection, query + " FETCH FIRST 5 ROWS ONLY", rows -> {
                int reported = 0;
                do {
                    if (reported == 4) {
                        reasons.add("additional_" + kind + "s");
                        break;
                    }
                    reasons.add(kind + ":" + rows.getString(1) + "/" + rows.getString(2));
                    reported++;
                } while (rows.next());
                return true;
            }, digest);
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
}
