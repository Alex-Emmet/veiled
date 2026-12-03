package net.methanium.veiled.infrastructure.persistence.cartography;

import com.google.gson.JsonObject;
import java.io.DataOutputStream;
import java.io.IOException;
import java.io.OutputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.security.DigestOutputStream;
import java.sql.Connection;
import java.sql.SQLException;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.HashSet;
import java.util.HexFormat;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.function.Function;
import net.methanium.veiled.hosting.catalogue.archive.CartographyArchiveRef;
import net.methanium.veiled.hosting.catalogue.archive.PackageHashes;
import net.methanium.veiled.hosting.catalogue.json.StrictJson;
import net.methanium.veiled.infrastructure.persistence.h2.Jdbc;
import net.methanium.veiled.map.cartography.model.CartographyDefinition;
import net.methanium.veiled.map.cartography.model.CartographyReadLease;
import net.methanium.veiled.map.cartography.model.MapPage;
import net.methanium.veiled.map.cartography.validation.CartographyLimits;
import net.methanium.veiled.map.cartography.validation.CartographyValidator;
import net.methanium.veiled.map.model.MapDefinition;
import net.methanium.veiled.map.persistence.MapCartographyFiles;
import net.methanium.veiled.map.persistence.MapDefinitionPublication;
import net.methanium.veiled.map.persistence.MapStore;
import net.methanium.veiled.network.codec.cartography.CartographyArchive;
import net.methanium.veiled.server.lifecycle.DetachedStorageDrain;

public final class NamedDraftCartography {
    public static final String TABLE = """
        CREATE CACHED TABLE IF NOT EXISTS map_storage.cartography_page (
            map_id UUID NOT NULL,
            page_hash CHAR(64) NOT NULL,
            content BLOB NOT NULL,
            CONSTRAINT cartography_page_key PRIMARY KEY (map_id, page_hash),
            CONSTRAINT cartography_page_map FOREIGN KEY (map_id) REFERENCES public.map_catalog(map_id)
        )
        """;
    public static final String PAGE_INDEX_TABLE = """
        CREATE CACHED TABLE IF NOT EXISTS map_storage.cartography_page_indexed (
            map_id UUID NOT NULL,
            page_id VARCHAR(80) NOT NULL,
            page_ordinal BIGINT NOT NULL,
            slot_layout INTEGER NOT NULL,
            slot_digest CHAR(64) NOT NULL,
            CONSTRAINT cartography_page_indexed_key PRIMARY KEY (map_id, page_id),
            CONSTRAINT cartography_page_indexed_ordinal UNIQUE (map_id, page_ordinal),
            CONSTRAINT cartography_page_indexed_map FOREIGN KEY (map_id) REFERENCES public.map_catalog(map_id)
        )
        """;

    public static final String BLOCK_TABLE = """
        CREATE CACHED TABLE IF NOT EXISTS map_storage.cartography_block (
            map_id UUID NOT NULL,
            block_hash CHAR(64) NOT NULL,
            content BLOB NOT NULL,
            CONSTRAINT cartography_block_key PRIMARY KEY (map_id, block_hash),
            CONSTRAINT cartography_block_map FOREIGN KEY (map_id) REFERENCES public.map_catalog(map_id)
        )
        """;
    public static final String SLOT_TABLE = slotTable("cartography_slot", "slot INTEGER NOT NULL,", "slot");
    public static final String INDEXED_SLOT_TABLE = slotTable("cartography_slot_indexed", """
        kind INTEGER NOT NULL,
        row_index BIGINT NOT NULL,
        column_index BIGINT NOT NULL,
        """, "kind, row_index, column_index");

    private static String slotTable(String table, String coordinates, String key) {
        return """
            CREATE CACHED TABLE IF NOT EXISTS map_storage.%1$s (
                map_id UUID NOT NULL,
                page_id VARCHAR(80) NOT NULL,
                %2$s
                block_hash CHAR(64) NOT NULL,
                byte_count INTEGER NOT NULL,
                record_count INTEGER NOT NULL,
                tile_mask INTEGER NOT NULL,
                tile_bytes INTEGER NOT NULL,
                CONSTRAINT %1$s_key PRIMARY KEY (map_id, page_id, %3$s),
                CONSTRAINT %1$s_block FOREIGN KEY (map_id, block_hash)
                    REFERENCES map_storage.cartography_block(map_id, block_hash)
            )
            """.formatted(table, coordinates, key);
    }

    private static final String FIELD = "draftCartography";
    private static final int ARCHIVE_FORMAT = 1;
    private static final int BLOCK_FORMAT = 2;
    private static final int INDEXED_BLOCK_FORMAT = 3;

    record Page(String id, CartographyArchiveRef archive) {
        Page {
            if (!CartographyValidator.validId(id)) throw new IllegalArgumentException("Invalid cartography page ID");
        }
    }

    record Color(String name, int argb) {}

    public sealed interface Document permits Root, BlockRoot, IndexedRoot {
        String base();
        int automatic();
        String fallback();
        List<Color> colors();
    }

    record Root(int format, String base, int automatic, String fallback, List<Color> colors, List<Page> pages) implements Document {
        Root {
            colors = List.copyOf(colors);
            pages = List.copyOf(pages);
            requireRoot(format, ARCHIVE_FORMAT, base, automatic, fallback, colors, pages, Page::id);
        }
    }

    record BlockRoot(int format, String base, int automatic, String fallback, List<Color> colors,
            List<DraftCartographyBlocks.Page> pages) implements Document {
        BlockRoot {
            colors = List.copyOf(colors);
            pages = List.copyOf(pages);
            requireRoot(format, BLOCK_FORMAT, base, automatic, fallback, colors, pages, DraftCartographyBlocks.Page::id);
            if (pages.stream().anyMatch(page -> page.layout() != DraftCartographyIndex.HISTORICAL))
                throw new IllegalArgumentException("Invalid historical cartography root");
        }
    }

    record IndexedRoot(int format, String base, int automatic, String fallback, List<Color> colors,
            int pageCount, String pageDigest) implements Document {
        IndexedRoot {
            colors = List.copyOf(colors);
            requireSettings(format, INDEXED_BLOCK_FORMAT, base, automatic, fallback, colors);
            if (pageCount < 1 || !DraftCartographyIndex.validDigest(pageDigest))
                throw new IllegalArgumentException("Invalid cartography draft page index reference");
        }
    }

    private NamedDraftCartography() {}

    private static <T> void requireRoot(int format, int expected, String base, int automatic, String fallback,
            List<Color> colors, List<T> pages, Function<T, String> id) {
        requireSettings(format, expected, base, automatic, fallback, colors);
        if (pages.isEmpty() || pages.size() > CartographyLimits.PAGES
                || pages.stream().map(id).distinct().count() != pages.size()
                || pages.stream().map(id).noneMatch(base::equals)) {
            throw new IllegalArgumentException("Invalid named draft cartography root");
        }
    }

    private static void requireSettings(int format, int expected, String base, int automatic, String fallback,
            List<Color> colors) {
        if (format != expected || !CartographyValidator.validId(base) || automatic < 0 || automatic > 1 || colors.size() > 64)
            throw new IllegalArgumentException("Invalid named draft cartography root");
        CartographyDefinition.PageFallback.valueOf(fallback);
    }

    public static String encodeMetadata(JsonObject metadata, String mapId) throws IOException {
        String json = StrictJson.GSON.toJson(metadata);
        if (json.getBytes(StandardCharsets.UTF_8).length > MapDefinitionPublication.MAX_DOCUMENT_BYTES) {
            throw new IOException("Draft exceeds map metadata limit");
        }
        root(metadata);
        MapStore.decodeMetadata(mapMetadata(metadata), mapId, true);
        return json;
    }

    public static JsonObject mapMetadata(JsonObject metadata) {
        if (!metadata.has(FIELD)) return metadata;
        var map = metadata.deepCopy();
        map.remove(FIELD);
        return map;
    }

    public static Document root(JsonObject metadata) throws IOException {
        if (!metadata.has(FIELD)) return null;
        if (!metadata.get(FIELD).isJsonObject()
                || MapCartographyFiles.reference(metadata) != null
                || metadata.has("cartography") && !metadata.get("cartography").isJsonNull()) {
            throw new IOException("Conflicting named draft cartography representations");
        }
        var root = metadata.getAsJsonObject(FIELD);
        long format = StrictJson.integer(root, "format");
        if (format == ARCHIVE_FORMAT) return StrictJson.decode(root, Root.class);
        if (format == BLOCK_FORMAT) return StrictJson.decode(root, BlockRoot.class);
        if (format == INDEXED_BLOCK_FORMAT) return StrictJson.decode(root, IndexedRoot.class);
        throw new IOException("Unsupported named draft cartography root format");
    }

    public static void verifyArchiveDrafts(Connection connection) throws SQLException {
        try (var statement = connection.prepareStatement("""
                SELECT draft_json FROM map_storage.named_map WHERE draft_json IS NOT NULL
                """); var rows = statement.executeQuery()) {
            while (rows.next()) {
                try {
                    var metadata = StrictJson.parse(rows.getString(1).getBytes(StandardCharsets.UTF_8));
                    var root = root(metadata);
                    if (root != null && !(root instanceof Root)) throw new SQLException("H2 named map schema differs");
                } catch (IOException | RuntimeException failure) {
                    throw new SQLException("Invalid draft in archive cartography schema", failure);
                }
            }
        }
    }

    public static CartographyReadLease open(Connection connection, UUID map, Document root) throws IOException, SQLException {
        var palette = new HashMap<String, Integer>();
        for (var color : root.colors()) {
            if (palette.putIfAbsent(color.name(), color.argb()) != null) throw new IOException("Duplicate named draft palette name");
        }
        var releases = new ArrayDeque<Runnable>();
        try {
            var pages = switch (root) {
                case Root legacy -> openArchives(connection, map, legacy, releases);
                case BlockRoot _, IndexedRoot _ -> {
                    var opened = DraftCartographyBlocks.open(connection, map, pageIndex(connection, map, root));
                    releases.add(opened.close());
                    yield opened.pages();
                }
            };
            var document = new CartographyDefinition(root.base(), root.automatic() == 1,
                CartographyDefinition.PageFallback.valueOf(root.fallback()), pages, palette);
            return CartographyReadLease.owned(document, () -> retire(map, releases));
        } catch (IOException | SQLException | RuntimeException | Error failure) {
            if (!releases.isEmpty()) retire(map, releases);
            throw failure;
        }
    }

    private static CompletableFuture<Void> retire(UUID map, ArrayDeque<Runnable> releases) {
        return DetachedStorageDrain.releaseAfterRetrying("draft cartography " + map, CompletableFuture.completedFuture(null), () -> {
            while (!releases.isEmpty()) {
                releases.getFirst().run();
                releases.removeFirst();
            }
        }).settled();
    }

    private static List<MapPage> openArchives(Connection connection, UUID map, Root root, ArrayDeque<Runnable> releases)
            throws IOException, SQLException {
        var pages = new ArrayList<MapPage>(root.pages().size());
        for (var entry : root.pages()) {
            var archive = entry.archive();
            var page = Jdbc.one(connection, """
                SELECT content FROM map_storage.cartography_page WHERE map_id = ? AND page_hash = ?
                """, row -> {
                    try (var input = row.getBinaryStream(1)) {
                        var opened = CartographyArchive.openVerified(input, archive);
                        releases.add(opened::close);
                        var book = opened.document();
                        if (book.pages().size() != 1 || !entry.id().equals(book.basePageId())) {
                            throw new IOException("Named draft archive contains a different page");
                        }
                        return book.pages().getFirst();
                    } catch (IOException invalid) {
                        throw new SQLException("Invalid named draft cartography page", invalid);
                    }
                }, map, archive.sha256());
            if (page == null || !entry.id().equals(page.id())) throw new IOException("Missing named draft cartography page " + entry.id());
            pages.add(page);
        }
        return pages;
    }

    public static String checkpoint(Connection connection, UUID map, MapDefinition definition, CartographyDefinition previous,
            Document previousRoot, boolean replay) throws IOException, SQLException {
        if (replay && previousRoot instanceof Root legacy) {
            return checkpointArchives(connection, map, definition, previous, legacy);
        }
        int format = replay && previousRoot instanceof BlockRoot block ? block.format() : INDEXED_BLOCK_FORMAT;
        var metadata = indexedMetadata(connection, map, definition, previous, previousRoot, true, format);
        if (previousRoot instanceof Root) prune(connection, map, List.of());
        return metadata;
    }

    public static String indexedMetadata(Connection connection, UUID map, MapDefinition definition, CartographyDefinition previous,
            Document previousRoot, boolean persist) throws IOException, SQLException {
        return indexedMetadata(connection, map, definition, previous, previousRoot, persist, INDEXED_BLOCK_FORMAT);
    }

    private static String indexedMetadata(Connection connection, UUID map, MapDefinition definition, CartographyDefinition previous,
            Document previousRoot, boolean persist, int format) throws IOException, SQLException {
        var metadata = MapCartographyFiles.metadata(definition, null);
        var book = definition.cartography();
        var before = pageIndex(connection, map, previousRoot);
        int layout = format == BLOCK_FORMAT ? DraftCartographyIndex.HISTORICAL : DraftCartographyIndex.SPARSE;
        var pages = DraftCartographyBlocks.checkpoint(connection, map, book, previous, before, persist, layout);
        if (persist && format == INDEXED_BLOCK_FORMAT)
            storePageIndex(connection, map, previousRoot instanceof IndexedRoot ? before : List.of(), pages);
        if (book != null && format == INDEXED_BLOCK_FORMAT) {
            var root = new IndexedRoot(format, book.basePageId(), book.automaticPageSelection() ? 1 : 0,
                book.fallback().name(), colors(book), pages.size(), pageDigest(pages));
            metadata.add(FIELD, StrictJson.GSON.toJsonTree(root));
        } else if (book != null) {
            var root = new BlockRoot(format, book.basePageId(), book.automaticPageSelection() ? 1 : 0,
                book.fallback().name(), colors(book), pages);
            var encoded = StrictJson.GSON.toJsonTree(root).getAsJsonObject();
            for (var page : encoded.getAsJsonArray("pages")) page.getAsJsonObject().remove("layout");
            metadata.add(FIELD, encoded);
        }
        return encodeMetadata(metadata, definition.id());
    }

    private static List<DraftCartographyBlocks.Page> pageIndex(Connection connection, UUID map, Document root)
            throws SQLException, IOException {
        if (root instanceof BlockRoot legacy) return legacy.pages();
        if (!(root instanceof IndexedRoot indexed)) return List.of();
        int[] ordinal = {0};
        var pages = Jdbc.rows(connection, """
            SELECT page_ordinal, page_id, slot_layout, slot_digest FROM map_storage.cartography_page_indexed
            WHERE map_id = ? ORDER BY page_ordinal
            """, row -> {
                if (row.getLong(1) != ordinal[0]++ || ordinal[0] > indexed.pageCount())
                    throw new SQLException("Cartography draft page ordering differs from its index");
                return new DraftCartographyBlocks.Page(row.getString(2), row.getString(4), row.getInt(3));
            }, map);
        if (pages.size() != indexed.pageCount() || !pageDigest(pages).equals(indexed.pageDigest())
                || pages.stream().noneMatch(page -> indexed.base().equals(page.id()))) {
            throw new IOException("Cartography draft page index differs from its stored root");
        }
        return pages;
    }

    private static void storePageIndex(Connection connection, UUID map, List<DraftCartographyBlocks.Page> before,
            List<DraftCartographyBlocks.Page> pages) throws SQLException {
        boolean sameOrder = before.size() == pages.size();
        for (int i = 0; sameOrder && i < pages.size(); i++) sameOrder = before.get(i).id().equals(pages.get(i).id());
        if (!sameOrder) Jdbc.update(connection, "DELETE FROM map_storage.cartography_page_indexed WHERE map_id = ?", map);

        for (int i = 0; i < pages.size(); i++) {
            var page = pages.get(i);
            if (sameOrder && page.equals(before.get(i))) continue;
            Jdbc.update(connection, """
                MERGE INTO map_storage.cartography_page_indexed (map_id, page_id, page_ordinal, slot_layout, slot_digest)
                KEY (map_id, page_id) VALUES (?, ?, ?, ?, ?)
                """, map, page.id(), (long) i, page.layout(), page.index());
        }
    }

    private static String pageDigest(List<DraftCartographyBlocks.Page> pages) throws IOException {
        var digest = PackageHashes.sha256Digest();
        try (var output = new DataOutputStream(new DigestOutputStream(OutputStream.nullOutputStream(), digest))) {
            for (var page : pages) {
                output.writeUTF(page.id());
                output.writeInt(page.layout());
                output.writeUTF(page.index());
            }
        }
        return HexFormat.of().formatHex(digest.digest());
    }

    public static String checkpointArchives(Connection connection, UUID map, MapDefinition definition, CartographyDefinition previous,
            Root previousRoot) throws IOException, SQLException {
        var metadata = MapCartographyFiles.metadata(definition, null);
        var book = definition.cartography();
        if (book != null) {
            var previousPages = new HashMap<String, CartographyArchiveRef>();
            if (previous != null && previousRoot != null) {
                for (var page : previousRoot.pages()) previousPages.put(page.id(), page.archive());
            }
            var pages = new ArrayList<Page>(book.pages().size());
            for (var page : book.pages()) {
                var archive = previousPages.get(page.id());
                if (archive == null || previous.page(page.id()) != page) {
                    int format = archive == null ? CartographyArchiveRef.LEGACY_FORMAT : archive.format();
                    archive = store(connection, map, page, format);
                }
                pages.add(new Page(page.id(), archive));
            }
            var root = new Root(ARCHIVE_FORMAT, book.basePageId(), book.automaticPageSelection() ? 1 : 0,
                book.fallback().name(), colors(book), pages);
            metadata.add(FIELD, StrictJson.GSON.toJsonTree(root));
            prune(connection, map, pages);
        } else prune(connection, map, List.of());

        return encodeMetadata(metadata, definition.id());
    }

    private static List<Color> colors(CartographyDefinition book) {
        return book.palette().entrySet().stream().sorted(Map.Entry.comparingByKey())
            .map(entry -> new Color(entry.getKey(), entry.getValue())).toList();
    }

    private static CartographyArchiveRef store(Connection connection, UUID map, MapPage page, int format) throws IOException, SQLException {
        var path = Files.createTempFile("veiled-draft-cartography-page-", ".bin");
        try {
            var book = new CartographyDefinition(page.id(), false, CartographyDefinition.PageFallback.BASE_PAGE, List.of(page));
            CartographyArchive.write(path, book, format);
            var reference = MapCartographyFiles.inspect(path);
            if (Jdbc.one(connection, """
                    SELECT 1 FROM map_storage.cartography_page WHERE map_id = ? AND page_hash = ?
                    """, result -> result.getInt(1), map, reference.sha256()) == null) {
                try (var input = Files.newInputStream(path);
                        var statement = Jdbc.prepare(connection, """
                            INSERT INTO map_storage.cartography_page (map_id, page_hash, content) VALUES (?, ?, ?)
                            """, map, reference.sha256())) {
                    statement.setBinaryStream(3, input, reference.bytes());
                    statement.executeUpdate();
                }
            }
            return reference;
        } finally {
            Files.deleteIfExists(path);
        }
    }

    private static void prune(Connection connection, UUID map, List<Page> pages) throws SQLException {
        var hashes = new HashSet<String>();
        for (var page : pages) hashes.add(page.archive().sha256());
        var arguments = new ArrayList<Object>();
        arguments.add(map);
        arguments.addAll(hashes);
        String predicate = hashes.isEmpty() ? "" : " AND page_hash NOT IN (" + String.join(", ", Collections.nCopies(hashes.size(), "?")) + ")";
        Jdbc.update(connection, "DELETE FROM map_storage.cartography_page WHERE map_id = ?" + predicate, arguments.toArray());
    }
}
