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
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.stream.Collectors;
import net.methanium.veiled.hosting.catalogue.json.StrictJson;
import net.methanium.veiled.infrastructure.persistence.cartography.NamedDraftCartography;
import net.methanium.veiled.map.cartography.model.CartographyReadLease;
import net.methanium.veiled.map.model.MapDefinition;
import net.methanium.veiled.map.model.MapIds;
import net.methanium.veiled.map.persistence.LegacySourceReader;
import net.methanium.veiled.map.persistence.MapCartographyFiles;
import net.methanium.veiled.map.persistence.MapStore;
import net.methanium.veiled.network.codec.cartography.CartographyArchive;
import net.methanium.veiled.server.lifecycle.DetachedStorageDrain;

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

    record Entry(String name, Revision head, OpenedDraft openedDraft) {
        MapDefinition draft() { return openedDraft == null ? null : openedDraft.definition(); }
    }

    record OpenedDraft(MapDefinition definition, CartographyReadLease cartography) implements AutoCloseable {
        @Override public void close() { cartography.retire(); }
    }

    record Draft(String json, Path archive) implements AutoCloseable {
        InputStream open() throws IOException { return archive == null ? null : Files.newInputStream(archive); }
        @Override public void close() throws IOException {
            if (archive != null) Files.deleteIfExists(archive);
        }
    }

    static void configure(Connection connection, Driver driver, boolean create) throws SQLException {
        NamedMapSchema.configure(connection, driver, create, TABLE);
    }

    static List<Entry> entries(H2SourceDatabase db) throws SQLException {
        return readDrafts(db, (connection, opened) -> Jdbc.rows(connection, ENTRY, row -> entry(connection, row, opened)));
    }

    static Map<String, Revision> heads(H2SourceDatabase db) throws SQLException {
        return db.read(connection -> Jdbc.rows(connection,
            "SELECT n.name, n.map_id, m.draft_ordinal " + NAMED_MAPS,
            row -> Map.entry(row.getString("name"), revision(row))).stream()
            .collect(Collectors.toMap(Map.Entry::getKey, Map.Entry::getValue)));
    }

    static Entry entry(H2SourceDatabase db, String name) throws SQLException {
        return readDrafts(db, (connection, opened) ->
            Jdbc.one(connection, ENTRY + " WHERE n.name = ?", row -> entry(connection, row, opened), name));
    }

    static OpenedDraft openPersistedDraft(H2SourceDatabase db, String name) throws SQLException {
        return readDrafts(db, (connection, opened) -> Jdbc.one(connection, """
            SELECT map_id, draft_json, draft_revision, cartography FROM map_storage.named_map WHERE name = ?
            """, row -> decode(connection, row, name, opened), name));
    }

    @FunctionalInterface
    private interface DraftRead<T> {
        T run(Connection connection, List<OpenedDraft> opened) throws SQLException;
    }

    private static <T> T readDrafts(H2SourceDatabase db, DraftRead<T> reader) throws SQLException {
        var opened = new ArrayList<OpenedDraft>();
        try {
            return db.read(connection -> {
                connection.setTransactionIsolation(Connection.TRANSACTION_SERIALIZABLE);
                connection.setAutoCommit(false);
                return reader.run(connection, opened);
            });
        } catch (SQLException | RuntimeException | Error failure) {
            opened.forEach(OpenedDraft::close);
            throw failure;
        }
    }

    private static final String NAMED_MAPS = """
        FROM map_storage.named_map n JOIN map_catalog m ON m.map_id = n.map_id
        """;
    private static final String ENTRY = "SELECT n.name, n.map_id, m.draft_ordinal, n.draft_json, n.draft_revision, n.cartography "
        + NAMED_MAPS;

    private static Entry entry(Connection connection, ResultSet row, List<OpenedDraft> opened) throws SQLException {
        String name = row.getString("name");
        return new Entry(name, revision(row), decode(connection, row, name, opened));
    }

    private static Revision revision(ResultSet row) throws SQLException {
        return new Revision(row.getObject("map_id", UUID.class), row.getLong("draft_ordinal"));
    }

    private static OpenedDraft decode(Connection connection, ResultSet row, String name, List<OpenedDraft> openedDrafts)
            throws SQLException {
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
            CartographyReadLease cartography;
            if (root != null) {
                cartography = NamedDraftCartography.open(connection, row.getObject("map_id", UUID.class), root);
            } else if (reference != null) {
                var opened = CartographyArchive.openVerified(archive, reference);
                cartography = CartographyReadLease.owned(opened.document(),
                    () -> DetachedStorageDrain.releaseAfterRetrying("draft cartography " + name,
                        CompletableFuture.completedFuture(null), opened).settled());
            } else {
                cartography = CartographyReadLease.resident(definition.cartography());
            }
            try {
                var opened = new OpenedDraft(definition.withCartography(cartography.document()), cartography);
                openedDrafts.add(opened);
                return opened;
            } catch (RuntimeException | Error failure) {
                cartography.retire();
                throw failure;
            }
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
            return new Draft(NamedDraftCartography.encodeMetadata(MapCartographyFiles.metadata(draft, reference), draft.id()), archive);
        } catch (IOException | RuntimeException failure) {
            if (archive != null) {
                try { Files.deleteIfExists(archive); }
                catch (IOException cleanup) { failure.addSuppressed(cleanup); }
            }
            throw failure;
        }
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

    static String checkpointIdentity(H2SourceDatabase database, UUID source, MapDefinition draft, MapDefinition previous)
            throws SQLException {
        return readDrafts(database, (tx, ignored) -> {
            var stored = storedDraft(tx, source, draft.id());
            try {
                var metadata = storedMetadata(stored);
                var root = metadata == null ? null : NamedDraftCartography.root(metadata);
                return NamedDraftCartography.indexedMetadata(tx, source, draft, retainedCartography(previous, stored), root, false);
            } catch (IOException failure) {
                throw new SQLException("Could not fingerprint draft metadata for " + draft.id(), failure);
            }
        });
    }

    static void checkpoint(Connection tx, UUID source, MapDefinition draft, MapDefinition previous) throws SQLException {
        lockWritable(tx, source, draft.id());
        var stored = storedDraft(tx, source, draft.id());
        if (stored == null || stored.revision() > draft.revision()) throw new SQLException("Draft metadata conflict for " + draft.id());
        try {
            var metadata = storedMetadata(stored);
            var originalArchive = metadata == null ? null : MapCartographyFiles.reference(metadata);
            if (stored.revision() == draft.revision() && originalArchive != null) {
                try (var original = encode(draft, originalArchive.format())) {
                    if (stored.json().equals(original.json())) return;
                }
                throw new SQLException("Draft metadata conflict for " + draft.id());
            }
            var root = metadata == null ? null : NamedDraftCartography.root(metadata);
            String json = NamedDraftCartography.checkpoint(tx, source, draft, retainedCartography(previous, stored),
                root, stored.revision() == draft.revision());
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

    private static StoredDraft storedDraft(Connection tx, UUID source, String name) throws SQLException {
        return Jdbc.one(tx, """
            SELECT draft_json, draft_revision FROM map_storage.named_map WHERE name = ? AND map_id = ?
            """, row -> new StoredDraft(row.getString(1), row.getLong(2)), name, source);
    }

    private static JsonObject storedMetadata(StoredDraft stored) throws IOException {
        return stored == null || stored.json() == null ? null : StrictJson.parse(stored.json().getBytes(StandardCharsets.UTF_8));
    }

    private static net.methanium.veiled.map.cartography.model.CartographyDefinition retainedCartography(MapDefinition previous,
            StoredDraft stored) {
        return previous != null && stored != null && previous.revision() == stored.revision() ? previous.cartography() : null;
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
