package net.methanium.veiled.hosting.catalogue.json;

import com.google.gson.JsonArray;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import net.methanium.veiled.hosting.catalogue.release.MapFamily;

public final class MapVersionPageJson {
    public static final int PAGE_ROWS = 16;
    public static final int ROW_BYTES = CatalogueIndexLimits.RELEASE_BYTES + 2048;
    public static final int PAGE_BYTES = PAGE_ROWS * ROW_BYTES + 2;

    private MapVersionPageJson() {}

    public static byte[] encode(List<MapFamily> versions) throws IOException {
        if (versions.size() > PAGE_ROWS) throw new IOException("Catalogue version page row limit");
        var document = new JsonArray();
        for (var version : versions) {
            if (version.releases().size() != 1) throw new IOException("Invalid catalogue version row");
            document.add(MapFamilyJson.encodeFamily(version));
        }
        byte[] bytes = StrictJson.GSON.toJson(document).getBytes(StandardCharsets.UTF_8);
        if (!decode(bytes).equals(versions)) throw new IOException("Catalogue version page failed round trip");
        return bytes;
    }

    public static List<MapFamily> decode(byte[] bytes) throws IOException {
        if (bytes.length > PAGE_BYTES) throw new IOException("Catalogue version page byte limit");
        var document = StrictJson.parseDocument(bytes);
        if (!document.isJsonArray() || document.getAsJsonArray().size() > PAGE_ROWS) {
            throw new IOException("Invalid catalogue version page");
        }

        var result = new ArrayList<MapFamily>();
        String previous = "";
        for (var entry : document.getAsJsonArray()) {
            if (!entry.isJsonObject()) throw new IOException("Invalid catalogue version row");
            var row = entry.getAsJsonObject();
            var releases = row.get("releases");
            if (releases == null || !releases.isJsonArray() || releases.getAsJsonArray().size() != 1)
                throw new IOException("Invalid catalogue version row");
            var version = MapFamilyJson.decodeFamily(row);
            String id = version.releases().getFirst().release().releaseId();
            if (previous.compareTo(id) >= 0) throw new IOException("Unordered catalogue version rows");
            previous = id;
            result.add(version);
        }
        return List.copyOf(result);
    }
}
