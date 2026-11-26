package net.methanium.veiled.relay;

import com.google.gson.JsonElement;
import com.google.gson.stream.JsonWriter;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.OutputStream;
import java.io.OutputStreamWriter;
import java.nio.charset.StandardCharsets;
import java.util.List;
import net.methanium.veiled.hosting.catalogue.json.CatalogueIndexLimits;
import net.methanium.veiled.hosting.catalogue.json.MapFamilyJson;
import net.methanium.veiled.hosting.catalogue.json.MapReleaseIndexJson;
import net.methanium.veiled.hosting.catalogue.json.StrictJson;
import net.methanium.veiled.hosting.catalogue.json.VersionedCatalogueJson;
import net.methanium.veiled.hosting.catalogue.release.MapFamily;
import net.methanium.veiled.hosting.catalogue.release.MapRelease;

final class CatalogueIndexEncoding {
    private CatalogueIndexEncoding() {}

    static final class Limit extends IOException {
        Limit(String message) { super(message); }
    }

    static byte[] families(List<MapFamily> families) throws IOException {
        return families(families, CatalogueIndexLimits.INDEX_BYTES);
    }

    static byte[] families(List<MapFamily> families, int maximumBytes) throws IOException {
        if (families.size() > CatalogueIndexLimits.FAMILY_COUNT) throw new IOException("Family count limit");
        byte[] encoded = encode(maximumBytes, writer -> {
            writer.beginObject().name("schema").value(3).name("families").beginArray();
            for (var family : families) write(writer, MapFamilyJson.encodeFamily(family));
            writer.endArray().endObject();
        });
        if (!MapFamilyJson.decode(StrictJson.parse(encoded)).equals(families)) {
            throw new IOException("Family index failed round trip");
        }
        return encoded;
    }

    static byte[] releases(List<MapRelease> releases) throws IOException {
        if (releases.size() > CatalogueIndexLimits.RELEASE_COUNT) throw new IOException("Release count limit");
        byte[] encoded = encode(CatalogueIndexLimits.INDEX_BYTES, writer -> {
            writer.beginArray();
            for (var release : releases) write(writer, VersionedCatalogueJson.releaseJson(release));
            writer.endArray();
        });
        if (!MapReleaseIndexJson.decode(StrictJson.parseDocument(encoded)).equals(releases)) {
            throw new IOException("Release index failed round trip");
        }
        return encoded;
    }

    static byte[] release(MapRelease release) throws IOException {
        byte[] encoded = encode(CatalogueIndexLimits.RELEASE_BYTES,
            writer -> write(writer, VersionedCatalogueJson.releaseJson(release)));
        if (!VersionedCatalogueJson.decodeRelease(StrictJson.parse(encoded)).equals(release)) {
            throw new IOException("Release descriptor failed round trip");
        }
        return encoded;
    }

    static void write(JsonWriter writer, JsonElement value) throws IOException {
        StrictJson.GSON.getAdapter(JsonElement.class).write(writer, value);
    }

    @FunctionalInterface
    interface JsonBody {
        void write(JsonWriter writer) throws IOException;
    }

    static byte[] encode(int limit, JsonBody body) throws IOException {
        var bytes = new ByteArrayOutputStream();
        var bounded = new OutputStream() {
            @Override public void write(int value) throws IOException {
                check(1);
                bytes.write(value);
            }

            @Override public void write(byte[] value, int offset, int length) throws IOException {
                check(length);
                bytes.write(value, offset, length);
            }

            private void check(int length) throws IOException {
                if (length > limit - bytes.size()) throw new Limit("Catalogue JSON byte limit");
            }
        };
        try (var writer = new JsonWriter(new OutputStreamWriter(bounded, StandardCharsets.UTF_8))) {
            body.write(writer);
        }
        return bytes.toByteArray();
    }
}
