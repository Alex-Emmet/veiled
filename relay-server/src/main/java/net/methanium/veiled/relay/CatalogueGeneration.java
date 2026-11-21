package net.methanium.veiled.relay;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import net.methanium.veiled.hosting.catalogue.release.MapFamily;
import net.methanium.veiled.hosting.catalogue.release.MapRelease;
import net.methanium.veiled.hosting.catalogue.json.VersionedCatalogueJson;
import net.methanium.veiled.hosting.catalogue.archive.PackageHashes;
import net.methanium.veiled.hosting.catalogue.archive.PackagePaths;
import net.methanium.veiled.hosting.catalogue.json.CatalogueIndexLimits;
import net.methanium.veiled.hosting.catalogue.json.MapFamilyJson;
import net.methanium.veiled.hosting.catalogue.json.MapReleaseIndexJson;
import net.methanium.veiled.hosting.catalogue.json.StrictJson;

record CatalogueGeneration(String families, String releases) {
    private static final String FORMAT = "veiled-catalogue-generation-v1";

    String encode() {
        return FORMAT + "\n" + families + "\n" + releases + "\n";
    }

    static CatalogueGeneration read(Path manifest, String identity) throws IOException {
        byte[] content = readBounded(manifest, 256);
        if (!PackageHashes.sha256(content).equals(identity)) throw new IOException("Catalogue generation digest mismatch");

        String[] lines = new String(content, java.nio.charset.StandardCharsets.US_ASCII).split("\n");
        if (lines.length != 3 || !FORMAT.equals(lines[0])) throw new IOException("Invalid catalogue generation format");
        return new CatalogueGeneration(PackagePaths.requireHash(lines[1]), PackagePaths.requireHash(lines[2]));
    }

    List<MapFamily> families(Path root) throws IOException {
        return MapFamilyJson.decode(StrictJson.parse(readIndex(root, families)));
    }

    List<MapRelease> releases(Path root) throws IOException {
        return MapReleaseIndexJson.decode(StrictJson.parseDocument(readIndex(root, releases)));
    }

    CatalogueSnapshot load(Path root) throws IOException {
        var indexedReleases = releases(root);
        validateDescriptors(root, indexedReleases);
        return new CatalogueSnapshot(families(root), indexedReleases);
    }

    static void validateDescriptors(Path root, List<MapRelease> releases) throws IOException {
        for (var release : releases) {
            Path descriptor = root.resolve("releases").resolve(release.releaseId() + ".json");
            var decoded = VersionedCatalogueJson.decodeRelease(
                StrictJson.read(descriptor, CatalogueIndexLimits.RELEASE_BYTES));
            if (!release.equals(decoded)) throw new IOException("Catalogue descriptor differs from generation");
        }
    }

    static byte[] readBounded(Path path, int maximum) throws IOException {
        try (var input = Files.newInputStream(path)) {
            byte[] bytes = input.readNBytes(maximum + 1);
            if (bytes.length > maximum) throw new IOException("Catalogue generation byte limit");
            return bytes;
        }
    }

    private static byte[] readIndex(Path root, String digest) throws IOException {
        var bytes = readBounded(root.resolve("generations").resolve(digest + ".index"), CatalogueIndexLimits.INDEX_BYTES);
        if (!PackageHashes.sha256(bytes).equals(digest)) throw new IOException("Catalogue index digest mismatch");
        return bytes;
    }
}
