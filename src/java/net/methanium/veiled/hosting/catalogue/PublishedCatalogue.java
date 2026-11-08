package net.methanium.veiled.hosting.catalogue;

import java.io.IOException;
import java.net.URI;
import java.net.http.*;
import java.security.MessageDigest;
import java.time.Duration;
import java.util.*;
import net.methanium.veiled.hosting.catalogue.*;
import net.methanium.veiled.map.cartography.*;
import net.methanium.veiled.network.CartographyCodec;

public final class PublishedCatalogue implements AutoCloseable {
    private final URI origin;
    private final HttpClient client=HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(10)).followRedirects(HttpClient.Redirect.NEVER).build();
    public PublishedCatalogue(URI origin) { this.origin=Objects.requireNonNull(origin); }
    public List<MapRelease> list() throws IOException,InterruptedException {
        var json=StrictJson.parseDocument(fetch("v1/maps",8*1024*1024));
        if (!json.isJsonArray() || json.getAsJsonArray().size()>10_000) throw new IOException("Catalogue list limit");
        var result=new ArrayList<MapRelease>();
        var ids=new HashSet<String>();
        for (var entry : json.getAsJsonArray()) {
            if (!entry.isJsonObject()) throw new IOException("Invalid catalogue row");
            var release=StrictJson.decode(entry.getAsJsonObject(),MapRelease.class);
            if (!ids.add(release.releaseId())) throw new IOException("Duplicate release identity"); result.add(release);
        }
        return List.copyOf(result);
    }
    public MapRelease authenticate(MapRelease selected) throws IOException,InterruptedException {
        var descriptor=StrictJson.decode(StrictJson.parse(fetch("v1/map-releases/"+selected.releaseId(),128*1024)),MapRelease.class);
        if (!descriptor.equals(selected)) throw new IOException("Pinned catalogue release changed"); return descriptor;
    }
    public CartographyDefinition preview(MapRelease selected) throws Exception {
        return CartographyCodec.decode(previewBytes(selected));
    }
    public byte[] previewBytes(MapRelease selected) throws Exception {
        var release=authenticate(selected); var preview=release.preview();
        if (preview==null || preview.bytes()>CartographyLimits.DOCUMENT_BYTES) throw new IOException("Preview unavailable");
        byte[] bytes=fetch("v1/map-previews/"+preview.sha256(),CartographyLimits.DOCUMENT_BYTES);
        if (bytes.length!=preview.bytes() || !HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(bytes)).equals(preview.sha256())) throw new IOException("Preview integrity mismatch");
        CartographyCodec.decode(bytes);
        return bytes;
    }
    private byte[] fetch(String relative,int maximum) throws IOException,InterruptedException {
        var response=client.send(HttpRequest.newBuilder(origin.resolve(relative)).timeout(Duration.ofSeconds(30)).GET().build(),info -> new BoundedHttpBody(maximum));
        if (response.statusCode()!=200) throw new IOException("Catalogue request failed, HTTP "+response.statusCode()); return response.body();
    }
    @Override public void close() { client.shutdownNow(); }
}
