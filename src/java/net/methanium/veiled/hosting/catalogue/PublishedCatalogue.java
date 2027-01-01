package net.methanium.veiled.hosting.catalogue;

import com.google.gson.JsonArray;
import com.google.gson.JsonObject;
import net.methanium.veiled.map.cartography.model.*;
import net.methanium.veiled.map.cartography.validation.*;

import net.methanium.veiled.hosting.catalogue.archive.PackageHashes;
import net.methanium.veiled.hosting.catalogue.archive.PackagePaths;
import net.methanium.veiled.hosting.catalogue.json.BoundedHttpBody;
import net.methanium.veiled.hosting.catalogue.json.CatalogueIndexLimits;
import net.methanium.veiled.hosting.catalogue.json.MapFamilyJson;
import net.methanium.veiled.hosting.catalogue.json.MapVersionPageJson;
import net.methanium.veiled.hosting.catalogue.json.StrictJson;
import net.methanium.veiled.hosting.catalogue.json.VersionedCatalogueJson;
import net.methanium.veiled.hosting.catalogue.panorama.PanoramaLimits;
import net.methanium.veiled.hosting.catalogue.panorama.PanoramaManifest;
import net.methanium.veiled.hosting.catalogue.panorama.PanoramaManifestCodec;
import net.methanium.veiled.hosting.catalogue.release.IndexedMapRelease;
import net.methanium.veiled.hosting.catalogue.release.MapFamily;
import net.methanium.veiled.hosting.catalogue.release.MapFamilyKey;
import net.methanium.veiled.hosting.catalogue.release.MapCompatibility;
import net.methanium.veiled.hosting.catalogue.release.InstalledMapSelection;
import net.methanium.veiled.hosting.catalogue.release.MapRelease;

import java.io.IOException;
import java.io.InputStream;
import java.net.URI;
import java.net.URLEncoder;
import java.net.http.*;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.*;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.TimeUnit;
import net.methanium.veiled.hosting.catalogue.*;
import net.methanium.veiled.network.codec.cartography.CartographyCodec;
import net.methanium.veiled.network.codec.cartography.CartographyArchive;
import net.methanium.veiled.hosting.catalogue.archive.CartographyPreviewPages;
import net.methanium.veiled.hosting.catalogue.archive.PackageFile;
import net.methanium.veiled.hosting.catalogue.archive.PackageLimits;

public final class PublishedCatalogue implements AutoCloseable {
    public record Page(List<MapFamily> rows, String nextCursor) {}
    public record FamilyPage(List<MapFamily> rows, String previousCursor, String nextCursor) {}
    public record HistoryPage(List<IndexedMapRelease> versions, String previousCursor, String nextCursor) {}

    public static final class RevisionChanged extends IOException {
        public RevisionChanged() { super("Catalogue changed during page traversal"); }
    }

    private final URI origin;
    private final HttpClient client=HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(10)).followRedirects(HttpClient.Redirect.NEVER).build();
    public PublishedCatalogue(URI origin) { this.origin=Objects.requireNonNull(origin); }

    public FamilyPage familyPage(String cursor, MapCompatibility compatibility) throws IOException, InterruptedException {
        var parameters = new StringJoiner("&", "v6/map-families?", "");
        parameters.add("compatibility=" + URLEncoder.encode(StrictJson.GSON.toJson(compatibility), StandardCharsets.UTF_8));
        if (cursor != null) parameters.add("cursor=" + URLEncoder.encode(cursor, StandardCharsets.UTF_8));
        var response = exchange(parameters.toString(), MapVersionPageJson.PAGE_BYTES + 64);
        if (response.statusCode() == 409) throw new RevisionChanged();
        var document = StrictJson.parse(body(response));
        if (!(document.get("families") instanceof JsonArray rows) || rows.size() > MapVersionPageJson.PAGE_ROWS) {
            throw new IOException("Invalid catalogue family summary");
        }
        for (var row : rows) {
            if (!(row instanceof JsonObject family) || !(family.get("releases") instanceof JsonArray releases) || releases.size() != 1) {
                throw new IOException("Invalid catalogue family summary row");
            }
        }
        var families = MapFamilyJson.decode(document);

        String previous = response.headers().firstValue("Veiled-Previous-Cursor").orElse(null);
        String next = response.headers().firstValue("Veiled-Next-Cursor").orElse(null);
        long position = familyPosition(cursor, null);
        if (previous != null && familyPosition(previous, cursor) >= position || next != null && familyPosition(next, cursor) <= position)
            throw new IOException("Invalid catalogue cursor order");
        return new FamilyPage(families, previous, next);
    }

    private static long familyPosition(String marker, String requested) throws IOException {
        if (marker == null) return 0;
        if (!marker.matches("[a-f0-9]{64}\\.[1-9][0-9]{0,18}") || requested != null && !sameCursorBinding(marker, requested))
            throw new IOException("Invalid catalogue cursor");
        try {
            return Long.parseLong(marker.substring(65));
        } catch (NumberFormatException invalid) {
            throw new IOException("Invalid catalogue cursor", invalid);
        }
    }

    public HistoryPage familyVersions(String cursor, MapFamilyKey family) throws IOException, InterruptedException {
        var parameters = new StringJoiner("&", "v6/map-family-versions?", "");
        parameters.add("family=" + URLEncoder.encode(StrictJson.GSON.toJson(family), StandardCharsets.UTF_8));
        if (cursor != null) parameters.add("cursor=" + URLEncoder.encode(cursor, StandardCharsets.UTF_8));
        var response = exchange(parameters.toString(), MapVersionPageJson.PAGE_BYTES);
        if (response.statusCode() == 409) throw new RevisionChanged();
        var rows = MapVersionPageJson.decode(body(response));
        if (rows.stream().anyMatch(row -> !row.key().equals(family))) {
            throw new IOException("Unexpected catalogue family");
        }
        var versions = rows.stream().map(row -> row.releases().getFirst())
            .sorted(Comparator.comparingLong(IndexedMapRelease::publicationSequence).reversed()).toList();
        for (int i = 1; i < versions.size(); i++) {
            if (versions.get(i - 1).publicationSequence() == versions.get(i).publicationSequence()) {
                throw new IOException("Duplicate catalogue publication sequence");
            }
        }
        if (cursor != null && !versions.isEmpty()) {
            boolean backward = cursor.charAt(65) == 'b';
            long boundary = Long.parseLong(cursor.substring(backward ? 66 : 65));
            if (backward ? versions.getLast().publicationSequence() <= boundary : versions.getFirst().publicationSequence() >= boundary)
                throw new IOException("Invalid catalogue history cursor order");
        }
        String previous = response.headers().firstValue("Veiled-Previous-Cursor").orElse(null);
        String next = response.headers().firstValue("Veiled-Next-Cursor").orElse(null);
        if (previous != null && (versions.isEmpty() || !validHistoryCursor(previous, cursor, "b" + versions.getFirst().publicationSequence()))
                || next != null && (versions.isEmpty() || !validHistoryCursor(next, cursor, Long.toString(versions.getLast().publicationSequence())))
                || previous != null && next != null && !sameCursorBinding(previous, next)) {
            throw new IOException("Invalid catalogue history cursor");
        }
        return new HistoryPage(versions, previous, next);
    }

    private static boolean validHistoryCursor(String marker, String requested, String position) {
        return marker.endsWith("." + position) && marker.length() == 65 + position.length()
            && marker.substring(0, 64).matches("[a-f0-9]{64}")
            && (requested == null || sameCursorBinding(marker, requested));
    }

    private static boolean sameCursorBinding(String first, String second) {
        return first.regionMatches(0, second, 0, 64);
    }

    public Page versionPage(String cursor, MapFamilyKey family, MapCompatibility compatibility, String search)
            throws IOException, InterruptedException {
        var parameters = new StringJoiner("&", "?", "").setEmptyValue("");
        if (cursor != null) parameters.add("cursor=" + URLEncoder.encode(cursor, StandardCharsets.UTF_8));
        if (family != null) parameters.add("family=" + URLEncoder.encode(StrictJson.GSON.toJson(family), StandardCharsets.UTF_8));
        if (compatibility != null) parameters.add("compatibility=" + URLEncoder.encode(StrictJson.GSON.toJson(compatibility), StandardCharsets.UTF_8));
        if (!search.isEmpty()) parameters.add("search=" + URLEncoder.encode(search, StandardCharsets.UTF_8));
        var response = exchange("v6/map-versions" + parameters, MapVersionPageJson.PAGE_BYTES);
        if (response.statusCode() == 409) throw new RevisionChanged();
        var versions = MapVersionPageJson.decode(body(response));
        String next = response.headers().firstValue("Veiled-Next-Cursor").orElse(null);
        if (next != null && (!next.matches("[a-f0-9]{64}\\.[a-z0-9_-]{1,128}")
                || cursor != null && (!next.regionMatches(0, cursor, 0, 64)
                    || next.substring(65).compareTo(cursor.substring(65)) <= 0))) {
            throw new IOException("Invalid catalogue cursor");
        }
        return new Page(versions, next);
    }
    public MapFamily family(MapRelease release) throws IOException,InterruptedException {
        var row = familyForRelease(release.releaseId());
        if (row == null) throw descriptorMismatch("Release has missing catalogue provenance");
        if (!row.releases().getFirst().release().equals(release)) {
            throw descriptorMismatch("Pinned catalogue release provenance changed");
        }
        return row;
    }

    public MapFamily familyForRelease(String releaseId) throws IOException, InterruptedException {
        var response = exchange("v6/map-versions/" + PackagePaths.requireId(releaseId), MapVersionPageJson.ROW_BYTES + 2);
        if (response.statusCode() == 404) return null;
        var rows = MapVersionPageJson.decode(body(response));
        if (rows.size() != 1 || !rows.getFirst().releases().getFirst().release().releaseId().equals(releaseId)) {
            throw descriptorMismatch("Pinned catalogue release provenance changed");
        }
        return rows.getFirst();
    }

    public MapRelease release(String releaseId, InstalledMapSelection selection) throws IOException, InterruptedException {
        var descriptor = release(releaseId);
        if (!descriptor.selection().equals(selection)) throw descriptorMismatch("Pinned catalogue selection changed");
        return descriptor;
    }

    private MapRelease release(String releaseId) throws IOException, InterruptedException {
        var response = exchange("v6/map-releases/" + PackagePaths.requireId(releaseId), CatalogueIndexLimits.RELEASE_BYTES);
        if (response.statusCode() == 404) throw descriptorMismatch("Release identity is not in the configured catalogue");
        var descriptor = VersionedCatalogueJson.decodeRelease(StrictJson.parse(body(response)));
        if (!descriptor.releaseId().equals(releaseId)) throw descriptorMismatch("Pinned catalogue release identity changed");
        return descriptor;
    }

    public MapRelease authenticate(MapRelease selected) throws IOException,InterruptedException {
        var descriptor = release(selected.releaseId());
        if (!descriptor.equals(selected)) throw descriptorMismatch("Pinned catalogue release changed");
        return descriptor;
    }

    private static CatalogueException descriptorMismatch(String message) {
        return new CatalogueException(CatalogueException.Reason.DESCRIPTOR_MISMATCH, message);
    }
    public CartographyDefinition preview(MapRelease selected) throws Exception {
        var preview = previewFile(selected);
        if (preview.bytes() > CartographyLimits.DOCUMENT_BYTES || CartographyPreviewPages.ROOT_PATH.equals(preview.path()))
            throw new IOException("Legacy preview unavailable");
        return readPreview("v1/map-previews/" + preview.sha256(), new CartographyCodec.Content(preview.bytes(), preview.sha256()),
            CartographyCodec::readVerified);
    }

    public CartographyDefinition legacyPreviewSource(MapRelease selected) throws IOException, InterruptedException {
        var preview = previewFile(selected);
        if (CartographyPreviewPages.ROOT_PATH.equals(preview.path())) throw new IOException("Legacy preview unavailable");
        return readPreview("v1/map-previews/" + preview.sha256(), new CartographyCodec.Content(preview.bytes(), preview.sha256()),
            CartographyCodec::readVerified);
    }

    public CartographyArchive.Opened openPagedPreview(MapRelease selected) throws IOException, InterruptedException {
        var preview = previewFile(selected);
        var root = previewRoot(selected, preview);
        var blocks = new CartographyPreviewBlocks(root, (block, maximum) ->
            fetch("v1/map-preview-pages/" + preview.sha256() + "?page=" + block, maximum));
        var opened = CartographyArchive.openVerified(root.archive(), blocks);
        if (!root.initialPageId().equals(opened.document().basePageId()) || opened.document().page(root.initialPageId()) == null) {
            opened.close();
            throw new IOException("Cartography preview initial page differs from its root");
        }
        return opened;
    }

    private PackageFile previewFile(MapRelease selected) throws IOException, InterruptedException {
        var preview = authenticate(selected).preview();
        if (preview == null || preview.bytes() > PackageLimits.deployment().maximumFileBytes()) throw new IOException("Preview unavailable");
        return preview;
    }

    private CartographyPreviewPages.Root previewRoot(MapRelease selected, PackageFile preview) throws IOException, InterruptedException {
        if (!CartographyPreviewPages.ROOT_PATH.equals(preview.path())) throw new IOException("Addressable preview unavailable");
        byte[] bytes = fetch("v1/map-previews/" + preview.sha256(), CartographyPreviewPages.ROOT_BYTES);
        if (bytes.length != preview.bytes() || !PackageHashes.sha256(bytes).equals(preview.sha256()))
            throw new IOException("Cartography preview root differs from its release");
        var root = CartographyPreviewPages.decode(bytes);
        var selection = selected.selection();
        if (!root.mapId().equals(selection.mapId()) || root.metadataRevision() != selection.metadataRevision()
                || root.artifactRevision() != selection.artifactRevision()
                || root.archive().bytes() > PackageLimits.deployment().maximumFileBytes())
            throw new IOException("Cartography preview does not describe the selected map revision");
        return root;
    }

    @FunctionalInterface
    private interface PreviewReader<T> {
        T read(InputStream source, CartographyCodec.Content content) throws IOException;
    }

    private <T> T readPreview(String path, CartographyCodec.Content content, PreviewReader<T> reader) throws IOException, InterruptedException {
        var request = HttpRequest.newBuilder(origin.resolve(path))
            .timeout(Duration.ofSeconds(30)).GET().build();
        var response = client.send(request, HttpResponse.BodyHandlers.ofInputStream());
        try (var source = response.body()) {
            if (response.statusCode() != 200) throw new IOException("Preview unavailable, HTTP " + response.statusCode());
            var deadline = new CompletableFuture<Void>().orTimeout(30, TimeUnit.SECONDS);
            deadline.exceptionallyAsync(timeout -> {
                try {
                    source.close();
                } catch (IOException closeFailure) {
                    timeout.addSuppressed(closeFailure);
                }
                return null;
            });
            try {
                return reader.read(source, content);
            } finally {
                deadline.complete(null);
            }
        }
    }
    public PanoramaManifest panorama(MapRelease selected,java.nio.file.Path target,java.util.function.BooleanSupplier cancelled) throws Exception {
        byte[] bytes=panoramaManifest(authenticate(selected));
        var manifest=PanoramaManifestCodec.decode(bytes);
        long total=bytes.length;for(var face:manifest.faces())total+=face.bytes();if(total>PanoramaLimits.MAX_ASSET_BYTES)throw new IOException("Panorama byte limit");
        java.nio.file.Files.createDirectories(target.resolve("faces"));java.nio.file.Files.write(target.resolve("manifest.json"),bytes);
        for(var face:manifest.faces()){
            if(cancelled.getAsBoolean())throw new java.util.concurrent.CancellationException();
            java.nio.file.Files.write(target.resolve(face.path()),face(face));
        }
        return manifest;
    }
    public byte[] panoramaFace(MapRelease release, String id) throws IOException, InterruptedException {
        var manifest = PanoramaManifestCodec.decode(panoramaManifest(release));
        return face(manifest.faces().stream().filter(face -> face.id().equals(id)).findFirst().orElseThrow());
    }
    private byte[] panoramaManifest(MapRelease release) throws IOException, InterruptedException {
        var descriptor = release.panorama();
        if (descriptor == null) throw new IOException("Panorama unavailable");
        byte[] bytes = fetch("v2/map-media/" + descriptor.reference().contentDigest(), PanoramaLimits.MAX_MANIFEST_BYTES);
        if (bytes.length != descriptor.manifest().bytes() || !PackageHashes.sha256(bytes).equals(descriptor.reference().contentDigest()))
            throw new IOException("Panorama manifest integrity mismatch");
        if (!java.util.Arrays.equals(bytes, PanoramaManifestCodec.encode(PanoramaManifestCodec.decode(bytes))))
            throw new IOException("Noncanonical panorama manifest");
        return bytes;
    }
    private byte[] face(net.methanium.veiled.hosting.catalogue.panorama.PanoramaFace face) throws IOException, InterruptedException {
        byte[] bytes = fetch("v2/map-media/" + face.sha256(), (int) PanoramaLimits.MAX_FACE_BYTES);
        if (bytes.length != face.bytes() || !PackageHashes.sha256(bytes).equals(face.sha256()))
            throw new IOException("Panorama face integrity mismatch");
        return bytes;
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
