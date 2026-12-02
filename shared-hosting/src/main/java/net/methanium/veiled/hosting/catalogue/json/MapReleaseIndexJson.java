package net.methanium.veiled.hosting.catalogue.json;

import com.google.gson.JsonElement;
import java.io.IOException;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import net.methanium.veiled.hosting.catalogue.release.MapRelease;

public final class MapReleaseIndexJson {
    private MapReleaseIndexJson() {}

    public static List<MapRelease> decode(JsonElement document) throws IOException {
        if (!document.isJsonArray() || document.getAsJsonArray().size() > CatalogueIndexLimits.RELEASE_COUNT) {
            throw new IOException("Catalogue list limit");
        }

        var result = new ArrayList<MapRelease>();
        var ids = new HashSet<String>();
        for (var entry : document.getAsJsonArray()) {
            if (!entry.isJsonObject()) throw new IOException("Invalid catalogue row");
            var release = VersionedCatalogueJson.decodeRelease(entry.getAsJsonObject());
            if (!ids.add(release.releaseId())) throw new IOException("Duplicate release identity");
            result.add(release);
        }
        return List.copyOf(result);
    }
}
