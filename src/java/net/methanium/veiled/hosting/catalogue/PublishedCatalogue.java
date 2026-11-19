package net.methanium.veiled.hosting.catalogue;

import net.methanium.veiled.map.cartography.model.*;
import net.methanium.veiled.map.cartography.validation.*;

import net.methanium.veiled.hosting.catalogue.archive.PackageHashes;
import net.methanium.veiled.hosting.catalogue.json.BoundedHttpBody;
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
        var json=StrictJson.parseDocument(fetch("v2/maps",8*1024*1024));
        if (!json.isJsonArray() || json.getAsJsonArray().size()>10_000) throw new IOException("Catalogue list limit");
        var result=new ArrayList<MapRelease>();
        var ids=new HashSet<String>();
        for (var entry : json.getAsJsonArray()) {
            if (!entry.isJsonObject()) throw new IOException("Invalid catalogue row");
            var release=VersionedCatalogueJson.decodeRelease(entry.getAsJsonObject());
            if (!ids.add(release.releaseId())) throw new IOException("Duplicate release identity"); result.add(release);
        }
        return List.copyOf(result);
    }
    public List<MapFamily> families() throws IOException,InterruptedException {
        return MapFamilyJson.decode(StrictJson.parse(fetch("v3/map-families",8*1024*1024)));
    }
    public MapFamily family(MapRelease release) throws IOException,InterruptedException {
        var matches=families().stream().filter(f -> f.releases().stream().anyMatch(v -> v.release().equals(release))).toList();
        if(matches.size()!=1)throw new CatalogueException(CatalogueException.Reason.DESCRIPTOR_MISMATCH,"Release has missing or ambiguous catalogue provenance");
        return matches.getFirst();
    }
    public MapRelease authenticate(MapRelease selected) throws IOException,InterruptedException {
        var descriptor=VersionedCatalogueJson.decodeRelease(StrictJson.parse(fetch("v2/map-releases/"+selected.releaseId(),128*1024)));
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
        try {
            var response=client.send(HttpRequest.newBuilder(origin.resolve(relative)).timeout(Duration.ofSeconds(30)).GET().build(),info -> new BoundedHttpBody(maximum));
            if (response.statusCode()!=200) throw new IOException("Catalogue request failed, HTTP "+response.statusCode()); return response.body();
        } catch(IOException failure) {throw new CatalogueException(CatalogueException.Reason.UNAVAILABLE,"Catalogue request failed",failure);}
    }
    @Override public void close() { client.shutdownNow(); }
}
