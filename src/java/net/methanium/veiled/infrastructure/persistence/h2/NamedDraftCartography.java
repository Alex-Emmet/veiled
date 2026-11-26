package net.methanium.veiled.infrastructure.persistence.h2;

import com.google.gson.JsonObject;
import java.io.IOException;
import java.nio.file.Files;
import java.sql.Connection;
import java.sql.SQLException;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.function.Function;
import net.methanium.veiled.hosting.catalogue.archive.CartographyArchiveRef;
import net.methanium.veiled.hosting.catalogue.json.StrictJson;
import net.methanium.veiled.map.cartography.model.CartographyDefinition;
import net.methanium.veiled.map.cartography.model.MapPage;
import net.methanium.veiled.map.cartography.validation.CartographyLimits;
import net.methanium.veiled.map.cartography.validation.CartographyValidator;
import net.methanium.veiled.map.model.MapDefinition;
import net.methanium.veiled.map.persistence.MapCartographyFiles;
import net.methanium.veiled.network.codec.cartography.CartographyArchive;

final class NamedDraftCartography {
    static final String TABLE = """
        CREATE CACHED TABLE IF NOT EXISTS map_storage.cartography_page (
            map_id UUID NOT NULL,
            page_hash CHAR(64) NOT NULL,
            content BLOB NOT NULL,
            CONSTRAINT cartography_page_key PRIMARY KEY (map_id, page_hash),
            CONSTRAINT cartography_page_map FOREIGN KEY (map_id) REFERENCES public.map_catalog(map_id)
        )
        """;

    private static final String FIELD = "draftCartography";
    private static final int ARCHIVE_FORMAT = 1;
    private static final int BLOCK_FORMAT = 2;

    record Page(String id, CartographyArchiveRef archive) {
        Page {
            if (!CartographyValidator.validId(id)) throw new IllegalArgumentException("Invalid cartography page ID");
        }
    }

    record Color(String name, int argb) {}

    sealed interface Document permits Root, BlockRoot {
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
        }
    }

    private NamedDraftCartography() {}

    private static <T> void requireRoot(int format, int expected, String base, int automatic, String fallback,
            List<Color> colors, List<T> pages, Function<T, String> id) {
        if (format != expected || automatic < 0 || automatic > 1 || colors.size() > 64
                || pages.isEmpty() || pages.size() > CartographyLimits.PAGES
                || pages.stream().map(id).distinct().count() != pages.size()
                || pages.stream().map(id).noneMatch(base::equals)) {
            throw new IllegalArgumentException("Invalid named draft cartography root");
        }
        CartographyDefinition.PageFallback.valueOf(fallback);
    }

    static JsonObject mapMetadata(JsonObject metadata) {
        if (!metadata.has(FIELD)) return metadata;
        var map = metadata.deepCopy();
        map.remove(FIELD);
        return map;
    }

    static Document root(JsonObject metadata) throws IOException {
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
        throw new IOException("Unsupported named draft cartography root format");
    }

    static CartographyDefinition open(Connection connection, UUID map, Document root) throws IOException, SQLException {
        var pages = switch (root) {
            case Root legacy -> openArchives(connection, map, legacy);
            case BlockRoot indexed -> DraftCartographyBlocks.open(connection, map, indexed.pages());
        };
        var palette = new HashMap<String, Integer>();
        for (var color : root.colors()) {
            if (palette.putIfAbsent(color.name(), color.argb()) != null) throw new IOException("Duplicate named draft palette name");
        }
        return new CartographyDefinition(root.base(), root.automatic() == 1,
            CartographyDefinition.PageFallback.valueOf(root.fallback()), pages, palette);
    }

    private static List<MapPage> openArchives(Connection connection, UUID map, Root root) throws IOException, SQLException {
        var pages = new ArrayList<MapPage>(root.pages().size());
        for (var entry : root.pages()) {
            var archive = entry.archive();
            var page = Jdbc.one(connection, """
                SELECT content FROM map_storage.cartography_page WHERE map_id = ? AND page_hash = ?
                """, row -> {
                    try (var input = row.getBinaryStream(1)) {
                        var book = CartographyArchive.read(input, archive);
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

    static String checkpoint(Connection connection, UUID map, MapDefinition definition, CartographyDefinition previous,
            Document previousRoot, boolean replay) throws IOException, SQLException {
        if (replay && previousRoot instanceof Root legacy) {
            return checkpointArchives(connection, map, definition, previous, legacy);
        }
        var metadata = MapCartographyFiles.metadata(definition, null);
        var book = definition.cartography();
        var before = previousRoot instanceof BlockRoot indexed ? indexed.pages() : List.<DraftCartographyBlocks.Page>of();
        var pages = DraftCartographyBlocks.checkpoint(connection, map, book, previous, before);
        if (book != null) {
            var root = new BlockRoot(BLOCK_FORMAT, book.basePageId(), book.automaticPageSelection() ? 1 : 0,
                book.fallback().name(), colors(book), pages);
            metadata.add(FIELD, StrictJson.GSON.toJsonTree(root));
        }
        if (previousRoot instanceof Root) prune(connection, map, List.of());
        return NamedMapDrafts.encodeMetadata(metadata, definition.id());
    }

    static String checkpointArchives(Connection connection, UUID map, MapDefinition definition, CartographyDefinition previous,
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

        return NamedMapDrafts.encodeMetadata(metadata, definition.id());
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
