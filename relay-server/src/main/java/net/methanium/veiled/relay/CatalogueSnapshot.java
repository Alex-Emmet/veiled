package net.methanium.veiled.relay;

import static net.methanium.veiled.relay.CatalogueDatabase.query;

import io.netty.buffer.ByteBuf;
import io.netty.buffer.Unpooled;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Path;
import java.sql.Connection;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Locale;
import net.methanium.veiled.hosting.catalogue.archive.PackageHashes;
import net.methanium.veiled.hosting.catalogue.json.CatalogueIndexLimits;
import net.methanium.veiled.hosting.catalogue.json.StrictJson;
import net.methanium.veiled.hosting.catalogue.json.MapFamilyJson;
import net.methanium.veiled.hosting.catalogue.json.MapVersionPageJson;
import net.methanium.veiled.hosting.catalogue.json.VersionedCatalogueJson;
import net.methanium.veiled.hosting.catalogue.release.IndexedMapRelease;
import net.methanium.veiled.hosting.catalogue.release.MapCompatibility;
import net.methanium.veiled.hosting.catalogue.release.MapFamily;
import net.methanium.veiled.hosting.catalogue.release.MapFamilyKey;

final class CatalogueSnapshot {
    private static final int PAGE_ROWS = MapVersionPageJson.PAGE_ROWS;
    private static final String VERSIONS = """
        SELECT r.*, f.family_key, f.display_name
        FROM releases r JOIN families f ON f.family_id = r.family_id
        """;

    static final class Index {
        private final byte[] bytes;
        private final String etag;

        private Index(byte[] bytes) {
            this.bytes = bytes;
            etag = "\"" + PackageHashes.sha256(bytes) + "\"";
        }

        String etag() { return etag; }
        ByteBuf body() { return Unpooled.wrappedBuffer(bytes).asReadOnly(); }
    }

    record VersionQuery(MapFamilyKey family, MapCompatibility compatibility) {}
    record Page(Index index, String nextCursor, String previousCursor) {
        Page(Index index, String nextCursor) { this(index, nextCursor, null); }
    }

    private record Family(long id, MapFamilyKey key, String name) {}

    private final Path database;
    private final String identity;
    private final boolean hasModern;
    private final boolean historical;

    CatalogueSnapshot(Path database, String identity) throws IOException {
        this.database = database;
        this.identity = identity;
        historical = false;
        hasModern = read(false, db -> {
            try (var format = query(db, "SELECT version FROM catalogue_format"); var row = format.executeQuery()) {
                if (!row.next() || row.getInt(1) != 1 || row.next()) throw new IOException("Unsupported catalogue database format");
            }
            return exists(db, "SELECT release_id FROM releases WHERE wire_version = 3 LIMIT 1");
        });
    }

    private CatalogueSnapshot(CatalogueSnapshot current) {
        database = current.database;
        identity = current.identity;
        hasModern = current.hasModern;
        historical = true;
    }

    CatalogueSnapshot historical() { return hasModern ? new CatalogueSnapshot(this) : this; }
    boolean hasModern() { return hasModern; }

    Index release(String id, int supportedWire) throws IOException {
        return read(null, db -> {
            try (var statement = query(db, "SELECT descriptor FROM releases WHERE release_id = ? AND wire_version <= ?", id, supportedWire);
                    var row = statement.executeQuery()) {
                return row.next() ? new Index(row.getBytes(1)) : null;
            }
        });
    }

    Index version(String id) throws IOException {
        return read(null, db -> {
            try (var statement = query(db, VERSIONS + " WHERE r.release_id = ?", id); var row = statement.executeQuery()) {
                return row.next() ? versionIndex(List.of(version(row))) : null;
            }
        });
    }

    Page versionPage(VersionQuery filter, String search, String cursor) throws IOException {
        String binding = binding("versions", filter, search);
        if (stale(cursor, binding, "[a-z0-9_-]{1,128}")) return null;
        String after = cursor == null ? "" : cursor.substring(65);
        return read(new Page(versionIndex(List.of()), null), db -> {
            Long family = filter.family() == null ? null : familyId(db, filter.family());
            if (filter.family() != null && family == null) return emptyVersions(cursor);
            var parameters = new ArrayList<>();
            String where = family == null ? " WHERE r.visible = TRUE" : " WHERE r.family_id = ?";
            String indexPrefix = family == null ? "visible" : "family";
            // H2 needs the equality columns in ORDER BY to stop at the page limit.
            String order = family == null ? "r.visible" : "r.family_id";
            if (family != null) parameters.add(family);
            if (filter.compatibility() != null) {
                where += " AND r.compatibility = ?";
                indexPrefix += "_compatibility";
                order += ", r.compatibility";
                parameters.add(CatalogueDatabase.compatibilityKey(filter.compatibility()));
            }
            if (cursor != null) {
                var position = new ArrayList<>(parameters);
                position.add(after);
                if (!exists(db, "SELECT r.release_id FROM releases r" + where + " AND r.release_id = ?", position.toArray()))
                    throw new IllegalArgumentException("Invalid catalogue cursor position");
            }
            parameters.add(after);
            var rows = new ArrayList<MapFamily>(PAGE_ROWS);
            String last = null;
            boolean more;
            try (var statement = query(db, """
                    SELECT r.*, f.family_key, f.display_name FROM (
                        SELECT * FROM releases r USE INDEX (%s_release) %s AND r.release_id > ?
                        ORDER BY %s, r.release_id LIMIT %d
                    ) r JOIN families f ON f.family_id = r.family_id ORDER BY r.release_id
                    """.formatted(indexPrefix, where, order, PAGE_ROWS + 1), parameters.toArray()); var result = statement.executeQuery()) {
                for (int scanned = 0; scanned < PAGE_ROWS && result.next(); scanned++) {
                    last = result.getString("release_id");
                    var version = version(result);
                    if (version.releases().getFirst().release().displayName().toLowerCase(Locale.ROOT).contains(search)) rows.add(version);
                }
                more = result.next();
            }
            return new Page(versionIndex(rows), more ? binding + "." + last : null);
        });
    }

    Page familyVersions(MapFamilyKey key, String cursor) throws IOException {
        String binding = binding("family versions", key, "");
        if (stale(cursor, binding, "b?[1-9][0-9]{0,18}")) return null;
        boolean backward = cursor != null && cursor.charAt(65) == 'b';
        long position = cursor == null ? 0 : Long.parseLong(cursor.substring(backward ? 66 : 65));
        return read(new Page(versionIndex(List.of()), null), db -> {
            Long id = familyId(db, key);
            if (id == null) return emptyVersions(cursor);
            if (cursor != null && !exists(db, "SELECT release_id FROM releases WHERE family_id = ? AND sequence_no = ?", id, position))
                throw new IllegalArgumentException("Invalid catalogue cursor position");
            var rows = new ArrayList<MapFamily>(PAGE_ROWS);
            String condition = cursor == null ? "" : backward ? " AND r.sequence_no > ?" : " AND r.sequence_no < ?";
            Object[] parameters = cursor == null ? new Object[] {id} : new Object[] {id, position};
            String direction = backward ? "ASC" : "DESC";
            try (var statement = query(db, """
                    SELECT r.*, f.family_key, f.display_name FROM (
                        SELECT * FROM releases r USE INDEX (family_sequence) WHERE r.family_id = ? %s
                        ORDER BY r.family_id %s, r.sequence_no %s LIMIT %d
                    ) r JOIN families f ON f.family_id = r.family_id ORDER BY r.sequence_no %s
                    """.formatted(condition, direction, direction, PAGE_ROWS, direction), parameters); var result = statement.executeQuery()) {
                while (result.next()) rows.add(version(result));
            }
            if (rows.isEmpty()) return emptyVersions(cursor);
            long largest = sequence(rows.get(backward ? rows.size() - 1 : 0));
            long smallest = sequence(rows.get(backward ? 0 : rows.size() - 1));
            String next = exists(db, "SELECT release_id FROM releases WHERE family_id = ? AND sequence_no < ? LIMIT 1", id, smallest)
                ? binding + "." + smallest : null;
            String previous = exists(db, "SELECT release_id FROM releases WHERE family_id = ? AND sequence_no > ? LIMIT 1", id, largest)
                ? binding + ".b" + largest : null;
            rows.sort(Comparator.comparing(row -> row.releases().getFirst().release().releaseId()));
            return new Page(versionIndex(rows), next, previous);
        });
    }

    Page familyPage(String cursor) throws IOException {
        return familyPage(cursor, null);
    }

    Page familyPage(String cursor, MapCompatibility summary) throws IOException {
        String binding = binding("families" + historical, summary, "");
        if (stale(cursor, binding, "[1-9][0-9]{0,18}")) return null;
        long after = cursor == null ? 0 : Long.parseLong(cursor.substring(65));
        return read(new Page(familyIndex(List.of()), null), db -> {
            if (cursor != null && !exists(db, "SELECT family_id FROM families WHERE family_id = ?", after))
                throw new IllegalArgumentException("Invalid catalogue cursor position");
            var families = familiesAfter(db, after, PAGE_ROWS + 1);
            boolean more = families.size() > PAGE_ROWS;
            if (more) families.removeLast();
            Index index;
            if (summary == null) {
                index = legacyFamilies(db, families);
            } else {
                var rows = new ArrayList<MapFamily>(families.size());
                for (var family : families) {
                    var recommended = recommendation(db, family.id(), summary);
                    rows.add(new MapFamily(family.key(), family.name(), List.of(recommended)));
                }
                index = familyIndex(rows);
            }
            String previous = null;
            if (summary != null && cursor != null) {
                try (var statement = query(db, """
                        SELECT family_id FROM families WHERE family_id <= ? ORDER BY family_id DESC LIMIT 1 OFFSET %d
                        """.formatted(PAGE_ROWS), after); var row = statement.executeQuery()) {
                    if (row.next()) previous = binding + "." + row.getLong(1);
                }
            }
            return new Page(index, more ? binding + "." + families.getLast().id() : null, previous);
        });
    }

    private static IndexedMapRelease recommendation(Connection db, long id, MapCompatibility compatibility) throws SQLException, IOException {
        var supported = recommendationForNavigation(db, id, compatibility);
        if (supported != null) return supported;
        if (compatibility.navigationFormat() == MapCompatibility.CORRIDOR_ENVELOPE_NAVIGATION_FORMAT) {
            for (int format = MapCompatibility.SPARSE_JUMP_NAVIGATION_FORMAT; format >= 8; format--) {
                var legacy = recommendationForNavigation(db, id, compatibility.withNavigationFormat(format));
                if (legacy != null) return legacy;
            }
        }

        try (var statement = query(db, "SELECT * FROM releases USE INDEX (family_sequence) WHERE family_id = ? ORDER BY family_id DESC, sequence_no DESC LIMIT 1", id);
                var row = statement.executeQuery()) {
            if (!row.next()) throw new IOException("Empty catalogue family");
            return CatalogueDatabase.indexed(row);
        }
    }

    private static IndexedMapRelease recommendationForNavigation(Connection db, long id, MapCompatibility compatibility)
            throws SQLException, IOException {
        var exact = recommendationForProfile(db, id, compatibility);
        if (exact != null) return exact;
        if (compatibility.runtimePreparationFormat() != null) {
            var legacy = recommendationForProfile(db, id, compatibility.withRuntimePreparationFormat(null));
            if (legacy != null) return legacy;
        }
        if (compatibility.productRevisionFormat() != null) {
            var sharedRevision = compatibility.withProductRevisionFormat(null);
            var shared = recommendationForProfile(db, id, sharedRevision);
            if (shared != null) return shared;
            if (compatibility.runtimePreparationFormat() != null) {
                var legacy = recommendationForProfile(db, id, sharedRevision.withRuntimePreparationFormat(null));
                if (legacy != null) return legacy;
            }
        }

        return null;
    }

    private static IndexedMapRelease recommendationForProfile(Connection db, long id, MapCompatibility compatibility) throws SQLException, IOException {
        try (var statement = query(db, """
                SELECT * FROM releases USE INDEX (family_recommendation) WHERE family_id = ? AND compatibility_base = ?
                ORDER BY family_id, compatibility_base, preferred DESC, sequence_no DESC LIMIT 1
                """, id, CatalogueDatabase.recommendationKey(compatibility)); var row = statement.executeQuery()) {
            return row.next() ? CatalogueDatabase.indexed(row) : null;
        }
    }

    Index families() throws IOException {
        return read(familyIndex(List.of()), db -> new Index(CatalogueIndexEncoding.encode(CatalogueIndexLimits.INDEX_BYTES, writer -> {
            writer.beginObject().name("schema").value(3).name("families").beginArray();
            try {
                long after = 0;
                int count = 0;
                while (true) {
                    var families = familiesAfter(db, after, PAGE_ROWS);
                    for (var family : families) {
                        if (++count > CatalogueIndexLimits.FAMILY_COUNT) throw new CatalogueIndexEncoding.Limit("Family count limit");
                        writeFamily(db, writer, family);
                        after = family.id();
                    }
                    if (families.size() < PAGE_ROWS) break;
                }
            } catch (SQLException failure) {
                throw new IOException("Could not read catalogue families", failure);
            }
            writer.endArray().endObject();
        })));
    }

    Index familyForRelease(String id) throws IOException {
        return read(null, db -> {
            try (var statement = query(db, VERSIONS + " WHERE r.release_id = ?" + (historical ? " AND r.wire_version < 3" : ""), id);
                    var row = statement.executeQuery()) {
                return row.next() ? legacyFamilies(db, List.of(family(row))) : null;
            }
        });
    }

    Index releases(boolean legacy, MapCompatibility compatibility) throws IOException {
        return read(new Index(new byte[] {'[', ']'}), db -> new Index(CatalogueIndexEncoding.encode(CatalogueIndexLimits.INDEX_BYTES, writer -> {
            String filter = legacy ? " AND wire_version = 1" : historical ? " AND wire_version < 3" : "";
            String table = "releases";
            String order = "release_id";
            if (compatibility != null) {
                filter += " AND compatibility = ?";
                table += legacy ? " USE INDEX (wire_compatibility_release)" : " USE INDEX (compatibility_release)";
                order = "compatibility, " + order;
            } else if (legacy) {
                table += " USE INDEX (wire_release)";
            }
            if (legacy) order = "wire_version, " + order;
            Object[] parameters = compatibility == null ? new Object[0] : new Object[] {CatalogueDatabase.compatibilityKey(compatibility)};
            writer.beginArray();
            try {
                String after = "";
                int count = 0;
                while (true) {
                    int window = 0;
                    Object[] seek = java.util.Arrays.copyOf(parameters, parameters.length + 1);
                    seek[parameters.length] = after;
                    try (var statement = query(db, "SELECT release_id, descriptor FROM " + table + " WHERE TRUE" + filter
                            + " AND release_id > ? ORDER BY " + order + " LIMIT " + PAGE_ROWS, seek); var rows = statement.executeQuery()) {
                        while (rows.next()) {
                            window++;
                            if (++count > CatalogueIndexLimits.RELEASE_COUNT) throw new CatalogueIndexEncoding.Limit("Release count limit");
                            after = rows.getString(1);
                            CatalogueIndexEncoding.write(writer, VersionedCatalogueJson.releaseJson(CatalogueDatabase.descriptor(rows.getBytes(2))));
                        }
                    }
                    if (window < PAGE_ROWS) break;
                }
            } catch (SQLException failure) {
                throw new IOException("Could not read catalogue releases", failure);
            }
            writer.endArray();
        })));
    }

    private ArrayList<Family> familiesAfter(Connection db, long after, int limit) throws IOException, SQLException {
        var families = new ArrayList<Family>(limit);
        try (var statement = query(db, familySelection() + " AND f.family_id > ? ORDER BY f.family_id LIMIT ?", after, limit);
                var rows = statement.executeQuery()) {
            while (rows.next()) families.add(family(rows));
        }
        return families;
    }

    private String familySelection() {
        return "SELECT f.* FROM families f WHERE " + (historical
            ? "EXISTS (SELECT 1 FROM releases r WHERE r.family_id = f.family_id AND r.wire_version < 3)" : "TRUE");
    }

    private Index legacyFamilies(Connection db, List<Family> families) throws IOException {
        return new Index(CatalogueIndexEncoding.encode(CatalogueIndexLimits.INDEX_BYTES, writer -> {
            writer.beginObject().name("schema").value(3).name("families").beginArray();
            for (var family : families) writeFamily(db, writer, family);
            writer.endArray().endObject();
        }));
    }

    private void writeFamily(Connection db, com.google.gson.stream.JsonWriter writer, Family family) throws IOException {
        writer.beginObject().name("key");
        CatalogueIndexEncoding.write(writer, StrictJson.GSON.toJsonTree(family.key()));
        writer.name("displayName").value(family.name()).name("releases").beginArray();
        String wire = historical ? " AND wire_version < 3" : "";
        try {
            int count = 0;
            long before = 0;
            while (true) {
                int window = 0;
                String seek = before == 0 ? "" : " AND sequence_no < ?";
                Object[] parameters = before == 0 ? new Object[] {family.id()} : new Object[] {family.id(), before};
                try (var statement = query(db, "SELECT * FROM releases USE INDEX (family_sequence) WHERE family_id = ?" + wire + seek
                        + " ORDER BY family_id DESC, sequence_no DESC LIMIT " + PAGE_ROWS, parameters); var rows = statement.executeQuery()) {
                    while (rows.next()) {
                        window++;
                        if (++count > 1024) throw new CatalogueIndexEncoding.Limit("Legacy family release count limit");
                        before = rows.getLong("sequence_no");
                        CatalogueIndexEncoding.write(writer, MapFamilyJson.encodeIndexedRelease(CatalogueDatabase.indexed(rows)));
                    }
                }
                if (window < PAGE_ROWS) break;
            }
        } catch (SQLException failure) {
            throw new IOException("Could not read catalogue history", failure);
        }
        writer.endArray().endObject();
    }

    private static MapFamily version(ResultSet row) throws IOException, SQLException {
        var family = family(row);
        return new MapFamily(family.key(), family.name(), List.of(CatalogueDatabase.indexed(row)));
    }

    private static Family family(ResultSet row) throws IOException, SQLException {
        return new Family(row.getLong("family_id"), CatalogueDatabase.familyKey(row.getString("family_key")), row.getString("display_name"));
    }

    private static Long familyId(Connection db, MapFamilyKey key) throws SQLException {
        try (var statement = query(db, "SELECT family_id FROM families WHERE family_key = ?", StrictJson.GSON.toJson(key));
                var row = statement.executeQuery()) {
            return row.next() ? row.getLong(1) : null;
        }
    }

    private static boolean exists(Connection db, String sql, Object... parameters) throws SQLException {
        try (var statement = query(db, sql, parameters); var row = statement.executeQuery()) {
            return row.next();
        }
    }

    private static long sequence(MapFamily row) { return row.releases().getFirst().publicationSequence(); }
    private static Index versionIndex(List<MapFamily> rows) throws IOException { return new Index(MapVersionPageJson.encode(rows)); }
    private static Index familyIndex(List<MapFamily> rows) throws IOException {
        return new Index(CatalogueIndexEncoding.families(rows, MapVersionPageJson.PAGE_BYTES + 32));
    }

    private static Page emptyVersions(String cursor) throws IOException {
        if (cursor != null) throw new IllegalArgumentException("Invalid catalogue cursor position");
        return new Page(versionIndex(List.of()), null);
    }

    private String binding(String type, Object filter, String search) {
        return PackageHashes.sha256(StrictJson.GSON.toJson(new Object[] {identity, type, filter, search}).getBytes(StandardCharsets.UTF_8));
    }

    private static boolean stale(String cursor, String binding, String position) {
        if (cursor == null) return false;
        if (!cursor.matches("[a-f0-9]{64}\\." + position)) throw new IllegalArgumentException("Invalid catalogue cursor");
        return !cursor.startsWith(binding + ".");
    }

    @FunctionalInterface
    private interface Read<T> { T run(Connection db) throws IOException, SQLException; }

    private <T> T read(T empty, Read<T> action) throws IOException {
        if (database == null) return empty;
        try (var db = CatalogueDatabase.open(database, true, true)) {
            return action.run(db);
        } catch (SQLException failure) {
            throw new IOException("Could not read catalogue generation " + identity, failure);
        }
    }
}
