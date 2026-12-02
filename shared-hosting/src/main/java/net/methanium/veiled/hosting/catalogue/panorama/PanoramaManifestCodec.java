package net.methanium.veiled.hosting.catalogue.panorama;

import net.methanium.veiled.hosting.catalogue.json.StrictJson;

import java.io.IOException;
import java.nio.charset.StandardCharsets;

public final class PanoramaManifestCodec {
    private PanoramaManifestCodec() {}

    public static PanoramaManifest decode(byte[] bytes) throws IOException {
        if (bytes.length > PanoramaLimits.MAX_MANIFEST_BYTES) throw new IOException("Panorama manifest byte limit");
        return StrictJson.decode(StrictJson.parse(bytes), PanoramaManifest.class);
    }

    /** UTF-8, no whitespace, fixed field/face order, decimal integers, and a final newline. */
    public static byte[] encode(PanoramaManifest manifest) {
        var json = new com.google.gson.JsonObject();
        json.addProperty("format", manifest.format());
        json.addProperty("encoding", manifest.encoding());
        json.addProperty("convention", manifest.convention());
        json.addProperty("edge", manifest.edge());
        var faces = new com.google.gson.JsonArray();
        for (var face : manifest.faces()) {
            var item = new com.google.gson.JsonObject();
            item.addProperty("id", face.id()); item.addProperty("path", face.path());
            item.addProperty("bytes", face.bytes()); item.addProperty("sha256", face.sha256());
            faces.add(item);
        }
        json.add("faces", faces);
        return (StrictJson.GSON.toJson(json) + "\n").getBytes(StandardCharsets.UTF_8);
    }
}
