package net.methanium.veiled.infrastructure.persistence.h2;

import static net.methanium.veiled.map.persistence.PathSourceRepository.*;

import com.google.gson.JsonObject;
import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.sql.Connection;
import java.sql.Driver;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Types;
import java.util.List;
import java.util.UUID;
import net.methanium.veiled.hosting.catalogue.json.StrictJson;
import net.methanium.veiled.map.model.MapDefinition;
import net.methanium.veiled.map.model.MapIds;
import net.methanium.veiled.map.persistence.LegacySourceReader;
import net.methanium.veiled.map.persistence.MapCartographyFiles;
import net.methanium.veiled.map.persistence.MapDefinitionPublication;
import net.methanium.veiled.map.persistence.MapStore;
import net.methanium.veiled.network.codec.cartography.CartographyArchive;

final class NamedMapDrafts {
    private static final String TABLE = """
        CREATE CACHED TABLE IF NOT EXISTS map_storage.named_map (
            name VARCHAR(80) CONSTRAINT named_map_key PRIMARY KEY,
            map_id UUID NOT NULL CONSTRAINT named_map_source UNIQUE,
            draft_json VARCHAR(16777216),
            draft_revision BIGINT NOT NULL CONSTRAINT named_map_revision CHECK (draft_revision >= 0),
            cartography BLOB,
            CONSTRAINT named_map_source_exists FOREIGN KEY (map_id) REFERENCES public.map_catalog(map_id)
        )
        """;

    record Entry(String name, Revision head, MapDefinition draft) {}

    record Draft(String json, Path archive) implements AutoCloseable {
        InputStream open() throws IOException { return archive == null ? null : Files.newInputStream(archive); }
        @Override public void close() throws IOException {
            if (archive != null) Files.deleteIfExists(archive);
        }
    }

    static void configure(Connection connection, Driver driver) throws SQLException {
        H2SourceDatabase.configureSchema(connection, driver, "MAP_STORAGE", "H2 named map schema differs",
            NamedMapDrafts::install, "CREATE TABLE map_catalog (map_id UUID PRIMARY KEY)",
            "CREATE TABLE source_revision (map_id UUID, ordinal BIGINT, PRIMARY KEY (map_id, ordinal))");
    }

    private static void install(Connection connection) throws SQLException {
        try (var statement = connection.createStatement()) {
            statement.execute("CREATE SCHEMA IF NOT EXISTS map_storage AUTHORIZATION sa");
            statement.execute(TABLE);
            statement.execute(MapRetirements.TABLE);
            statement.execute(NamedDraftCartography.TABLE);
            statement.execute(DraftCartographyIndex.BLOCK_TABLE);
            statement.execute(DraftCartographyIndex.SLOT_TABLE);
        }
    }

    static List<Entry> entries(H2SourceDatabase db) throws SQLException {
        return readDrafts(db, connection -> Jdbc.rows(connection, ENTRY, row -> entry(connection, row)));
    }

    static Entry entry(H2SourceDatabase db, String name) throws SQLException {
        return readDrafts(db, connection -> Jdbc.one(connection, ENTRY + " WHERE n.name = ?", row -> entry(connection, row), name));
    }

    static MapDefinition persistedDraft(H2SourceDatabase db, String name) throws SQLException {
        return readDrafts(db, connection -> Jdbc.one(connection, """
            SELECT map_id, draft_json, draft_revision, cartography FROM map_storage.named_map WHERE name = ?
            """, row -> decode(connection, row, name), name));
    }

    private static <T> T readDrafts(H2SourceDatabase db, H2SourceDatabase.Task<T> reader) throws SQLException {
        return db.read(connection -> {
            connection.setTransactionIsolation(Connection.TRANSACTION_SERIALIZABLE);
            connection.setAutoCommit(false);
            return reader.run(connection);
        });
    }

    private static final String ENTRY = """
        SELECT n.name, n.map_id, m.draft_ordinal, n.draft_json, n.draft_revision, n.cartography
        FROM map_storage.named_map n JOIN map_catalog m ON m.map_id = n.map_id
        """;

    private static Entry entry(Connection connection, ResultSet row) throws SQLException {
        String name = row.getString("name");
        return new Entry(name, new Revision(row.getObject("map_id", UUID.class), row.getLong("draft_ordinal")), decode(connection, row, name));
    }

    private static MapDefinition decode(Connection connection, ResultSet row, String name) throws SQLException {
        String json = row.getString("draft_json");
        long revision = row.getLong("draft_revision");
        try (var archive = row.getBinaryStream("cartography")) {
            if (json == null && revision == 0 && archive == null) return null;
            if (json == null || revision < 1) throw new IOException("Missing draft metadata");
            var metadata = StrictJson.parse(json.getBytes(StandardCharsets.UTF_8));
            var reference = MapCartographyFiles.reference(metadata);
            var root = NamedDraftCartography.root(metadata);
            var definition = MapStore.decodeMetadata(NamedDraftCartography.mapMetadata(metadata), name, true);
            if (definition.revision() != revision || (reference == null) != (archive == null) || root != null && archive != null) {
                throw new IOException("Invalid draft identity or archive");
            }
            if (root != null) {
                return definition.withCartography(NamedDraftCartography.open(connection, row.getObject("map_id", UUID.class), root));
            }
            return reference == null ? definition : definition.withCartography(
                CartographyArchive.read(archive, reference));
        } catch (IOException | RuntimeException failure) {
            throw new SQLException("Invalid draft for " + name, failure);
        }
    }

    static Draft encode(MapDefinition draft) throws IOException {
        return encode(draft, CartographyArchive.FORMAT);
    }

    private static Draft encode(MapDefinition draft, int format) throws IOException {
        Path archive = draft.hasCartography() ? Files.createTempFile("veiled-named-draft-", ".bin") : null;
        try {
            if (archive != null) CartographyArchive.write(archive, draft.cartography(), format);
            var reference = archive == null ? null : MapCartographyFiles.inspect(archive);
            return new Draft(encodeMetadata(MapCartographyFiles.metadata(draft, reference), draft.id()), archive);
        } catch (IOException | RuntimeException failure) {
            if (archive != null) {
                try { Files.deleteIfExists(archive); }
                catch (IOException cleanup) { failure.addSuppressed(cleanup); }
            }
            throw failure;
        }
    }

    static String encodeMetadata(JsonObject metadata, String mapId) throws IOException {
        String json = StrictJson.GSON.toJson(metadata);
        if (json.getBytes(StandardCharsets.UTF_8).length > MapDefinitionPublication.MAX_DOCUMENT_BYTES) {
            throw new IOException("Draft exceeds map metadata limit");
        }
        NamedDraftCartography.root(metadata);
        MapStore.decodeMetadata(NamedDraftCartography.mapMetadata(metadata), mapId, true);
        return json;
    }

    static Revision create(H2SourceDatabase db, MapDefinition initial, boolean checkpoint) throws IOException, SQLException {
        UUID source = LegacySourceReader.identity("native-map/" + initial.id());
        var captured = new LegacySourceReader(initial, source);
        if (!captured.unresolvedBindings().isEmpty()) throw new IOException("New map contains unresolved path bindings");
        var configuration = new java.util.ArrayList<List<? extends Value>>();
        var revision = captured.revision();
        try (captured) {
            PathSourceImportVerification.visit(revision, captured::points, page -> configuration.add(page.stream().map(Point::new).toList()));
            PathSourceImportVerification.visit(revision, captured::links, page -> configuration.add(page.stream().map(Link::new).toList()));
            PathSourceImportVerification.visit(revision, captured::destinations, configuration::add);
            PathSourceImportVerification.visit(revision, captured::destinations, page -> configuration.add(page.stream()
                .map(destination -> captured.policy(destination.id()).orElseThrow()).toList()));
            PathSourceImportVerification.visit(revision, captured::approaches, configuration::add);
        }

        return db.read(connection -> H2Transactions.write(connection, tx -> {
            var existing = Jdbc.one(tx, "SELECT map_id FROM map_storage.named_map WHERE name = ?",
                row -> row.getObject(1, UUID.class), initial.id());
            if (existing != null) {
                if (!existing.equals(source)) throw new SQLException("Conflicting native map identity " + initial.id());
                if (checkpoint) checkpoint(tx, existing, initial, null);
                return H2PathSourceRepository.head(tx, existing);
            }

            Revision head = H2PathSourceRepository.insertMap(tx, source);
            for (var page : configuration) {
                if (page.isEmpty()) continue;
                var edit = new Edit(head, LegacySourceReader.identity("native-init/" + source + "/" + head.ordinal()),
                    LegacySourceReader.identity("native-map-actor"), page.stream().<Change>map(Put::new).toList());
                var outcome = SourceEdits.write(tx, SourceEdits.prepare(edit, page.size()), page.size());
                if (outcome.kind() != OutcomeKind.APPLIED) throw new SQLException("New source import rejected for " + initial.id());
                head = outcome.committed().orElseThrow();
            }
            register(tx, initial.id(), source);
            if (checkpoint) checkpoint(tx, source, initial, null);
            return head;
        }));
    }

    static List<Change> destinationChanges(List<Destination> previous, MapDefinition draft) {
        var remaining = new java.util.HashMap<UUID, Destination>();
        for (var destination : previous) remaining.put(destination.id(), destination);

        var changes = new java.util.ArrayList<Change>();
        for (var destination : LegacySourceReader.destinations(draft)) {
            if (!destination.equals(remaining.remove(destination.id()))) changes.add(new Put(destination));
        }
        for (UUID removed : remaining.keySet()) changes.add(new Delete(Kind.DESTINATION, removed));
        return changes;
    }

    static void save(Connection tx, UUID source, MapDefinition draft, Draft document, InputStream archive) throws SQLException {
        lockWritable(tx, source, draft.id());
        try (var statement = Jdbc.prepare(tx, """
                UPDATE map_storage.named_map SET draft_json = ?, draft_revision = ?, cartography = ?
                WHERE name = ? AND map_id = ? AND draft_revision < ?
                """, document.json(), draft.revision())) {
            if (archive == null) statement.setNull(3, Types.BLOB);
            else statement.setBinaryStream(3, archive);
            statement.setString(4, draft.id());
            statement.setObject(5, source);
            statement.setLong(6, draft.revision());
            if (statement.executeUpdate() == 1) return;
        }
        var existing = Jdbc.one(tx, "SELECT draft_json FROM map_storage.named_map WHERE name = ? AND map_id = ? AND draft_revision = ?",
            row -> row.getString(1), draft.id(), source, draft.revision());
        if (!document.json().equals(existing)) throw new SQLException("Draft metadata conflict for " + draft.id());
    }

    private record StoredDraft(String json, long revision) {}

    static void checkpoint(Connection tx, UUID source, MapDefinition draft, MapDefinition previous) throws SQLException {
        lockWritable(tx, source, draft.id());
        var stored = Jdbc.one(tx, """
            SELECT draft_json, draft_revision FROM map_storage.named_map WHERE name = ? AND map_id = ?
            """, row -> new StoredDraft(row.getString(1), row.getLong(2)), draft.id(), source);
        if (stored == null || stored.revision() > draft.revision()) throw new SQLException("Draft metadata conflict for " + draft.id());
        try {
            var metadata = stored.json() == null ? null : StrictJson.parse(stored.json().getBytes(StandardCharsets.UTF_8));
            var originalArchive = metadata == null ? null : MapCartographyFiles.reference(metadata);
            if (stored.revision() == draft.revision() && originalArchive != null) {
                try (var original = encode(draft, originalArchive.format())) {
                    if (stored.json().equals(original.json())) return;
                }
                throw new SQLException("Draft metadata conflict for " + draft.id());
            }
            var root = metadata == null ? null : NamedDraftCartography.root(metadata);
            var retained = previous != null && previous.revision() == stored.revision() ? previous.cartography() : null;
            String json = NamedDraftCartography.checkpoint(tx, source, draft, retained, root, stored.revision() == draft.revision());
            if (!json.equals(stored.json()) && Jdbc.update(tx, """
                    UPDATE map_storage.named_map SET draft_json = ?, draft_revision = ?, cartography = NULL
                    WHERE name = ? AND map_id = ? AND draft_revision < ?
                    """, json, draft.revision(), draft.id(), source, draft.revision()) != 1) {
                throw new SQLException("Draft metadata conflict for " + draft.id());
            }
        } catch (IOException failure) {
            throw new SQLException("Could not checkpoint draft cartography for " + draft.id(), failure);
        }
    }

    private static void lockWritable(Connection tx, UUID source, String name) throws SQLException {
        SourceEdits.lock(tx, source);
        if (MapRetirements.contains(tx, source)) throw new SQLException("Map is retired: " + name);
    }

    static void register(Connection connection, String name, UUID source) throws SQLException {
        var existing = Jdbc.one(connection, "SELECT map_id FROM map_storage.named_map WHERE name = ?",
            row -> row.getObject(1, UUID.class), name);
        if (existing == null) {
            MapIds.require(name);
            Jdbc.update(connection, "INSERT INTO map_storage.named_map VALUES (?, ?, NULL, 0, NULL)", name, source);
        } else if (!existing.equals(source)) {
            throw new SQLException("Named source map identity changed for " + name);
        }
    }

    private NamedMapDrafts() {}
}
