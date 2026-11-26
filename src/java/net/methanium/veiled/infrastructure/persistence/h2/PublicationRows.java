package net.methanium.veiled.infrastructure.persistence.h2;

import static net.methanium.veiled.map.publication.PublicationRepository.*;

import java.sql.Connection;
import java.sql.SQLException;
import java.util.EnumMap;
import java.util.HexFormat;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import net.methanium.veiled.map.persistence.PathSourceRepository.Revision;
import net.methanium.veiled.map.publication.PublicationReceiptBinding;

final class PublicationRows {
    record Stored(Intent intent, Outcome outcome) {}
    private record Header(UUID map, UUID actor, long source, Digest worldSnapshot, UUID expectedHead, Policy policy,
            State state, UUID observedHead, long observedDraft) {}

    static Stored stored(Connection connection, UUID id) throws SQLException {
        var header = Jdbc.one(connection, "SELECT * FROM publication_intent WHERE publication_id = ?", row ->
            new Header(row.getObject("map_id", UUID.class), row.getObject("actor_id", UUID.class), row.getLong("source_ordinal"),
                digest(row.getBytes("world_digest")), row.getObject("expected_head", UUID.class),
                Policy.valueOf(row.getString("policy")), State.valueOf(row.getString("state")),
                row.getObject("observed_head", UUID.class), row.getLong("observed_draft")), id);
        if (header == null) return null;

        var required = new EnumMap<ArtifactKind, Compatibility>(ArtifactKind.class);
        var optional = new EnumMap<ArtifactKind, Compatibility>(ArtifactKind.class);
        try (var statement = Jdbc.prepare(connection, "SELECT * FROM publication_requirement WHERE publication_id = ?", id);
                var rows = statement.executeQuery()) {
            while (rows.next()) {
                var contracts = rows.getBoolean("required") ? required : optional;
                contracts.put(ArtifactKind.valueOf(rows.getString("artifact_kind")), new Compatibility(rows.getInt("format_version"),
                    rows.getString("compiler_identity"), digest(rows.getBytes("semantic_digest")), rows.getString("validator_identity")));
            }
        }
        var intent = new Intent(id, header.actor(), new Revision(header.map(), header.source()), header.worldSnapshot(),
            Optional.ofNullable(header.expectedHead()), header.policy(), required, optional);
        return new Stored(intent, new Outcome(header.state(), Optional.ofNullable(header.observedHead()),
            new Revision(header.map(), header.observedDraft())));
    }

    static Outcome checked(Stored stored, Intent request) throws SQLException {
        if (stored == null) throw new SQLException("Unknown publication " + request.id());
        if (!stored.intent().equals(request)) throw new SQLException("Publication identity conflict " + request.id());
        return stored.outcome();
    }

    static UUID head(Connection connection, UUID map) throws SQLException {
        return Jdbc.one(connection, "SELECT publication_id FROM publication_head WHERE map_id = ?",
            row -> row.getObject(1, UUID.class), map);
    }

    static Outcome begin(Connection connection, Intent intent) throws SQLException {
        var map = intent.source().mapId();
        long draft = SourceEdits.lock(connection, map).ordinal();
        var stored = stored(connection, intent.id());
        if (stored != null) return checked(stored, intent);

        var retained = sourceAvailable(connection, intent.source());
        if (retained == null) throw new SQLException("Unknown publication source " + intent.source());

        var head = head(connection, map);
        State state = conflict(intent, head, draft);
        if (state == State.PENDING && !retained) state = State.SOURCE_CONFLICT;
        Jdbc.update(connection, """
            INSERT INTO publication_intent VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?)
            """, intent.id(), intent.actor(), map, intent.source().ordinal(), bytes(intent.worldSnapshot()),
            intent.expectedHead().orElse(null), intent.policy().name(), state.name(), head, draft);
        writeRequirements(connection, intent.id(), intent.required(), true);
        writeRequirements(connection, intent.id(), intent.optional(), false);
        if (state == State.PENDING) retainSource(connection, intent, "PUBLICATION_INTENT");
        return new Outcome(state, Optional.ofNullable(head), new Revision(map, draft));
    }

    static Outcome finish(Connection connection, Intent intent, Map<ArtifactKind, Receipt> verified,
            boolean cancel) throws SQLException {
        var map = intent.source().mapId();
        long draft = SourceEdits.lock(connection, map).ordinal();
        var existing = checked(stored(connection, intent.id()), intent);
        if (existing.state() != State.PENDING) return existing;

        UUID observedHead = head(connection, map);
        State state = cancel ? State.CANCELLED : conflict(intent, observedHead, draft);
        if (state == State.PENDING && !Boolean.TRUE.equals(sourceAvailable(connection, intent.source()))) {
            state = State.SOURCE_CONFLICT;
        }
        if (state == State.PENDING) {
            if (!verified.keySet().containsAll(intent.required().keySet()) || !verified.equals(artifacts(connection, intent))) {
                return existing;
            }
            retainSource(connection, intent, "PUBLICATION");
            Jdbc.update(connection, "INSERT INTO publication_manifest (publication_id) VALUES (?)", intent.id());
            Jdbc.update(connection, "MERGE INTO publication_head (map_id, publication_id) VALUES (?, ?)", map, intent.id());
            state = State.COMMITTED;
        } else {
            Jdbc.update(connection, "DELETE FROM publication_artifact WHERE publication_id = ?", intent.id());
        }
        Jdbc.update(connection, "DELETE FROM source_retention_root WHERE map_id = ? AND root_kind = 'PUBLICATION_INTENT' AND root_id = ?",
            map, intent.id());
        Jdbc.update(connection, "UPDATE publication_intent SET state = ?, observed_head = ?, observed_draft = ? WHERE publication_id = ?",
            state.name(), observedHead, draft, intent.id());
        return new Outcome(state, Optional.ofNullable(observedHead), new Revision(map, draft));
    }

    static Map<ArtifactKind, Receipt> artifacts(Connection connection, Intent intent) throws SQLException {
        var artifacts = new EnumMap<ArtifactKind, Receipt>(ArtifactKind.class);
        try (var statement = Jdbc.prepare(connection, """
                SELECT a.artifact_kind, b.digest, b.byte_length, b.media_kind, a.validation_result, a.binding_digest
                FROM publication_artifact a JOIN publication_blob b ON a.blob_digest = b.digest
                WHERE a.publication_id = ?
                """, intent.id()); var rows = statement.executeQuery()) {
            while (rows.next()) {
                var kind = ArtifactKind.valueOf(rows.getString(1));
                var blob = new Blob(digest(rows.getBytes(2)), rows.getLong(3), rows.getString(4));
                var validation = new ValidatedArtifact(blob, intent.compatibility(kind), digest(rows.getBytes(5)));
                var receipt = PublicationReceiptBinding.receipt(intent, kind, validation);
                if (!receipt.bindingDigest().equals(digest(rows.getBytes(6)))) {
                    throw new SQLException("Invalid persisted publication receipt " + intent.id() + "/" + kind);
                }
                artifacts.put(kind, receipt);
            }
        }
        return Map.copyOf(artifacts);
    }

    private static void writeRequirements(Connection connection, UUID id, Map<ArtifactKind, Compatibility> contracts,
            boolean required) throws SQLException {
        for (var entry : contracts.entrySet()) {
            var compatibility = entry.getValue();
            Jdbc.update(connection, "INSERT INTO publication_requirement VALUES (?, ?, ?, ?, ?, ?, ?)", id, entry.getKey().name(),
                compatibility.formatVersion(), compatibility.compilerIdentity(), bytes(compatibility.semanticDigest()),
                compatibility.validatorIdentity(), required);
        }
    }

    private static void retainSource(Connection connection, Intent intent, String kind) throws SQLException {
        Jdbc.update(connection, "INSERT INTO source_retention_root VALUES (?, ?, ?, ?)",
            intent.source().mapId(), kind, intent.id(), intent.source().ordinal());
    }

    private static Boolean sourceAvailable(Connection connection, Revision source) throws SQLException {
        return Jdbc.one(connection, """
            SELECT s.retained AND NOT EXISTS (SELECT 1 FROM map_storage.retired_map r WHERE r.map_id = s.map_id)
            FROM source_revision s WHERE s.map_id = ? AND s.ordinal = ?
            """, row -> row.getBoolean(1), source.mapId(), source.ordinal());
    }

    private static State conflict(Intent intent, UUID head, long draft) {
        if (!intent.expectedHead().equals(Optional.ofNullable(head))) return State.HEAD_CONFLICT;
        if (intent.policy() == Policy.CURRENT_DRAFT && draft != intent.source().ordinal()) return State.SOURCE_CONFLICT;
        return State.PENDING;
    }

    static Digest digest(byte[] bytes) {
        return new Digest(HexFormat.of().formatHex(bytes));
    }

    static byte[] bytes(Digest digest) {
        return HexFormat.of().parseHex(digest.hex());
    }

    private PublicationRows() {}
}
