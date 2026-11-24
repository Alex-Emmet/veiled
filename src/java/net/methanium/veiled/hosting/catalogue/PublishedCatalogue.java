package net.methanium.veiled.hosting.catalogue;

import net.methanium.veiled.map.cartography.model.*;
import net.methanium.veiled.map.cartography.validation.*;

import net.methanium.veiled.hosting.catalogue.archive.PackageHashes;
import net.methanium.veiled.hosting.catalogue.json.BoundedHttpBody;
import net.methanium.veiled.hosting.catalogue.json.CatalogueIndexLimits;
import net.methanium.veiled.hosting.catalogue.json.MapReleaseIndexJson;
import net.methanium.veiled.hosting.catalogue.json.MapFamilyJson;
import net.methanium.veiled.hosting.catalogue.json.StrictJson;
import net.methanium.veiled.hosting.catalogue.json.VersionedCatalogueJson;
import net.methanium.veiled.hosting.catalogue.panorama.PanoramaLimits;
import net.methanium.veiled.hosting.catalogue.panorama.PanoramaManifest;
import net.methanium.veiled.hosting.catalogue.panorama.PanoramaManifestCodec;
import net.methanium.veiled.hosting.catalogue.release.MapFamily;
import net.methanium.veiled.hosting.catalogue.release.MapRelease;

import java.io.IOException;
import java.net.URI;
import java.net.http.*;
import java.security.MessageDigest;
import java.time.Duration;
import java.util.*;
import net.methanium.veiled.hosting.catalogue.*;
import net.methanium.veiled.network.codec.cartography.CartographyCodec;

public final class PublishedCatalogue implements AutoCloseable {
    private final URI origin;
    private final HttpClient client=HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(10)).followRedirects(HttpClient.Redirect.NEVER).build();
    public PublishedCatalogue(URI origin) { this.origin=Objects.requireNonNull(origin); }
    public List<MapRelease> list() throws IOException,InterruptedException {
        var response = exchange("v3/maps", CatalogueIndexLimits.INDEX_BYTES);
        byte[] encoded = response.statusCode() == 404 ? fetch("v2/maps", CatalogueIndexLimits.INDEX_BYTES) : body(response);
        return MapReleaseIndexJson.decode(StrictJson.parseDocument(encoded));
    }
    public List<MapFamily> families() throws IOException,InterruptedException {
        var result = new ArrayList<MapFamily>();
        var seen = new HashSet<net.methanium.veiled.hosting.catalogue.release.MapFamilyKey>();
        String cursor = null;
        String endpoint = "v5/map-families";
        do {
            var response = exchange(cursor == null ? endpoint : endpoint + "?cursor=" + cursor,
                CatalogueIndexLimits.INDEX_BYTES);
            if (cursor == null && response.statusCode() == 404) {
                endpoint = "v4/map-families";
                response = exchange(endpoint, CatalogueIndexLimits.INDEX_BYTES);
                if (response.statusCode() == 404)
                    return MapFamilyJson.decode(StrictJson.parse(fetch("v3/map-families", CatalogueIndexLimits.INDEX_BYTES)));
            }
            if (response.statusCode() == 409) throw new IOException("Catalogue changed during page traversal");
            for (var family : MapFamilyJson.decode(StrictJson.parse(body(response)))) {
                if (!seen.add(family.key())) throw new IOException("Duplicate catalogue family across pages");
                result.add(family);
            }
            String next = response.headers().firstValue("Veiled-Next-Cursor").orElse(null);
            if (next != null && (!next.matches("[a-f0-9]{64}\\.[1-9][0-9]{0,9}")
                    || !next.substring(65).equals(Integer.toString(result.size()))
                    || cursor != null && (next.equals(cursor) || !next.regionMatches(0, cursor, 0, 64)))) {
                throw new IOException("Invalid catalogue cursor");
            }
            cursor = next;
        } while (cursor != null);
        return List.copyOf(result);
    }
    public MapFamily family(MapRelease release) throws IOException,InterruptedException {
        var response = exchange("v5/map-release-family/" + release.releaseId(), CatalogueIndexLimits.INDEX_BYTES);
        if (response.statusCode() == 404 && release.wireVersion() < 3)
            response = exchange("v4/map-release-family/" + release.releaseId(), CatalogueIndexLimits.INDEX_BYTES);
        var candidates = response.statusCode() == 404 ? families() : MapFamilyJson.decode(StrictJson.parse(body(response)));
        var matches=candidates.stream().filter(f -> f.releases().stream().anyMatch(v -> v.release().equals(release))).toList();
        if(matches.size()!=1)throw new CatalogueException(CatalogueException.Reason.DESCRIPTOR_MISMATCH,"Release has missing or ambiguous catalogue provenance");
        return matches.getFirst();
    }
    public MapRelease authenticate(MapRelease selected) throws IOException,InterruptedException {
        String version = selected.wireVersion() == 3 ? "v3" : "v2";
        var descriptor=VersionedCatalogueJson.decodeRelease(StrictJson.parse(fetch(version + "/map-releases/"+selected.releaseId(),CatalogueIndexLimits.RELEASE_BYTES)));
        if (!descriptor.equals(selected)) throw new CatalogueException(CatalogueException.Reason.DESCRIPTOR_MISMATCH,"Pinned catalogue release changed"); return descriptor;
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
    public PanoramaManifest panorama(MapRelease selected,java.nio.file.Path target,java.util.function.BooleanSupplier cancelled) throws Exception {
        var release=authenticate(selected);var descriptor=release.panorama();
        if(descriptor==null)throw new IOException("Panorama unavailable");
        byte[] bytes=fetch("v2/map-media/"+descriptor.reference().contentDigest(),PanoramaLimits.MAX_MANIFEST_BYTES);
        if(bytes.length!=descriptor.manifest().bytes() || !PackageHashes.sha256(bytes).equals(descriptor.reference().contentDigest()))throw new IOException("Panorama manifest integrity mismatch");
        var manifest=PanoramaManifestCodec.decode(bytes);
        if(!java.util.Arrays.equals(bytes,PanoramaManifestCodec.encode(manifest)))throw new IOException("Noncanonical panorama manifest");
        long total=bytes.length;for(var face:manifest.faces())total+=face.bytes();if(total>PanoramaLimits.MAX_ASSET_BYTES)throw new IOException("Panorama byte limit");
        java.nio.file.Files.createDirectories(target.resolve("faces"));java.nio.file.Files.write(target.resolve("manifest.json"),bytes);
        for(var face:manifest.faces()){
            if(cancelled.getAsBoolean())throw new java.util.concurrent.CancellationException();
            bytes=fetch("v2/map-media/"+face.sha256(),(int)PanoramaLimits.MAX_FACE_BYTES);
            if(bytes.length!=face.bytes() || !PackageHashes.sha256(bytes).equals(face.sha256()))throw new IOException("Panorama face integrity mismatch");
            java.nio.file.Files.write(target.resolve(face.path()),bytes);
        }
        return manifest;
    }
    private byte[] fetch(String relative,int maximum) throws IOException,InterruptedException {
        return body(exchange(relative, maximum));
    }

    private HttpResponse<byte[]> exchange(String relative, int maximum) throws IOException, InterruptedException {
        try {
            return client.send(HttpRequest.newBuilder(origin.resolve(relative)).timeout(Duration.ofSeconds(30)).GET().build(),
                info -> new BoundedHttpBody(maximum));
        } catch(IOException failure) {throw new CatalogueException(CatalogueException.Reason.UNAVAILABLE,"Catalogue request failed",failure);}
    }

    private static byte[] body(HttpResponse<byte[]> response) throws IOException {
        if (response.statusCode() != 200) {
            throw new CatalogueException(CatalogueException.Reason.UNAVAILABLE,
                "Catalogue request failed, HTTP " + response.statusCode());
        }
        return response.body();
    }

    @Override public void close() { client.shutdownNow(); }
}
