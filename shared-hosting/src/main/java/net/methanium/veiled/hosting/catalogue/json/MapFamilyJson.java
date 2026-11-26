package net.methanium.veiled.hosting.catalogue.json;

import net.methanium.veiled.hosting.catalogue.release.IndexedMapRelease;
import net.methanium.veiled.hosting.catalogue.release.MapFamily;
import net.methanium.veiled.hosting.catalogue.release.MapFamilyKey;

import com.google.gson.*;
import java.io.IOException;
import java.util.*;

public final class MapFamilyJson {
    private MapFamilyJson() {}
    public static JsonObject encode(List<MapFamily> families) {
        var document = new JsonObject(); document.addProperty("schema", 3);
        var rows = new JsonArray();
        for (var family : families) {
            rows.add(encodeFamily(family));
        }
        document.add("families", rows); return document;
    }

    public static JsonObject encodeFamily(MapFamily family) {
        var row = new JsonObject();
        row.add("key", StrictJson.GSON.toJsonTree(family.key()));
        row.addProperty("displayName", family.displayName());
        var releases = new JsonArray();
        for (var indexed : family.releases()) releases.add(encodeIndexedRelease(indexed));
        row.add("releases", releases);
        return row;
    }

    public static JsonObject encodeIndexedRelease(IndexedMapRelease indexed) {
        var release = new JsonObject();
        release.add("release", VersionedCatalogueJson.releaseJson(indexed.release()));
        release.addProperty("versionLabel", indexed.versionLabel());
        release.addProperty("publicationSequence", indexed.publicationSequence());
        release.addProperty("preferred", indexed.preferred());
        release.addProperty("expandedBytes", indexed.expandedBytes());
        return release;
    }

    public static List<MapFamily> decode(JsonObject document) throws IOException {
        try {
            if (!document.keySet().equals(Set.of("schema", "families")) || StrictJson.integer(document,"schema") != 3)
                throw new IOException("Unsupported family catalogue schema");
            var rows = document.getAsJsonArray("families");
            if (rows == null || rows.size() > CatalogueIndexLimits.FAMILY_COUNT) throw new IOException("Family count limit");
            var result = new ArrayList<MapFamily>(); var keys = new HashSet<MapFamilyKey>();
            for (var element : rows) {
                var family = decodeFamily(element.getAsJsonObject());
                if (!keys.add(family.key())) throw new IOException("Duplicate family");
                result.add(family);
            }
            return List.copyOf(result);
        } catch (RuntimeException invalid) { throw new IOException("Invalid family catalogue", invalid); }
    }

    static MapFamily decodeFamily(JsonObject row) throws IOException {
        try {
            if (!row.keySet().equals(Set.of("key", "displayName", "releases"))) throw new IOException("Invalid family fields");
            var key = StrictJson.decode(row.getAsJsonObject("key"), MapFamilyKey.class);
            var releases = new ArrayList<IndexedMapRelease>();
            for (var value : row.getAsJsonArray("releases")) {
                var indexed = value.getAsJsonObject();
                if (!indexed.keySet().equals(Set.of("release", "versionLabel", "publicationSequence", "preferred", "expandedBytes"))) {
                    throw new IOException("Invalid indexed release fields");
                }
                if (!indexed.get("preferred").isJsonPrimitive() || !indexed.getAsJsonPrimitive("preferred").isBoolean()) {
                    throw new IOException("Invalid preference");
                }
                releases.add(new IndexedMapRelease(VersionedCatalogueJson.decodeRelease(indexed.getAsJsonObject("release")),
                    text(indexed, "versionLabel"), StrictJson.integer(indexed, "publicationSequence"),
                    indexed.get("preferred").getAsBoolean(), StrictJson.integer(indexed, "expandedBytes")));
            }
            return new MapFamily(key, text(row, "displayName"), releases);
        } catch (RuntimeException invalid) { throw new IOException("Invalid family catalogue", invalid); }
    }

    private static String text(JsonObject object, String name) throws IOException {
        var value = object.get(name);
        if (value == null || !value.isJsonPrimitive() || !value.getAsJsonPrimitive().isString()) {
            throw new IOException("Invalid family text: " + name);
        }
        return value.getAsString();
    }
}
