package net.methanium.veiled.relay;

import net.methanium.veiled.hosting.catalogue.archive.PackageArchive;
import net.methanium.veiled.hosting.catalogue.archive.PackageLimits;
import net.methanium.veiled.hosting.catalogue.archive.PackageHashes;
import net.methanium.veiled.hosting.catalogue.archive.PackagePaths;
import net.methanium.veiled.hosting.catalogue.archive.PackageScratch;
import net.methanium.veiled.hosting.catalogue.json.CatalogueIndexLimits;
import net.methanium.veiled.hosting.catalogue.json.MapFamilyJson;
import net.methanium.veiled.hosting.catalogue.json.StrictJson;
import net.methanium.veiled.hosting.catalogue.json.VersionedCatalogueJson;
import net.methanium.veiled.hosting.catalogue.panorama.PanoramaManifestCodec;
import net.methanium.veiled.hosting.catalogue.release.IndexedMapRelease;
import net.methanium.veiled.hosting.catalogue.release.MapFamily;
import net.methanium.veiled.hosting.catalogue.release.MapFamilyKey;
import net.methanium.veiled.hosting.catalogue.release.MapRelease;

import java.io.IOException;
import java.nio.channels.FileChannel;
import java.nio.charset.StandardCharsets;
import java.nio.file.*;
import java.util.*;

public final class CatalogueStore {
    private final Path root;
    private final PackageLimits limits = PackageLimits.deployment();

    public CatalogueStore(Path root) { this.root = root.toAbsolutePath().normalize(); }

    public List<MapFamily> families() throws IOException {
        Path index = root.resolve("families.json");
        return Files.exists(index) ? MapFamilyJson.decode(StrictJson.read(index, CatalogueIndexLimits.INDEX_BYTES)) : List.of();
    }

    public List<MapRelease> releases() throws IOException {
        Path directory = root.resolve("releases");
        if (!Files.isDirectory(directory)) return List.of();
        var result = new ArrayList<MapRelease>();
        try (var paths = Files.list(directory)) {
            for (Path path : paths.filter(file -> file.getFileName().toString().matches("[a-z0-9_-]+\\.json")).sorted().toList()) {
                var release = VersionedCatalogueJson.decodeRelease(StrictJson.read(path, CatalogueIndexLimits.RELEASE_BYTES));
                if (!path.getFileName().toString().equals(release.releaseId() + ".json")) throw new IOException("Release identity mismatch");
                result.add(release);
                if (result.size() > CatalogueIndexLimits.RELEASE_COUNT) throw new IOException("Catalogue count limit");
            }
        }
        return List.copyOf(result);
    }

    public Path object(String kind, String identity) {
        return switch (kind) {
            case "map-releases" -> root.resolve("releases").resolve(PackagePaths.requireId(identity) + ".json");
            case "map-packages" -> root.resolve("packages").resolve(PackagePaths.requireHash(identity));
            case "map-previews" -> root.resolve("previews").resolve(PackagePaths.requireHash(identity));
            case "map-media" -> root.resolve("media").resolve(PackagePaths.requireHash(identity));
            default -> throw new IllegalArgumentException("Unknown catalogue object");
        };
    }

    /** Offline operator operation. Publisher access is the service account's filesystem permission. */
    public void importRelease(Path directory) throws IOException {
        importRelease(directory, "operator", null, null);
    }
    public void importRelease(Path directory, String publisherId, String versionLabel, Boolean preferred) throws IOException {
        Files.createDirectories(root);
        try (var channel = FileChannel.open(root.resolve(".publisher.lock"), StandardOpenOption.CREATE, StandardOpenOption.WRITE);
                var lock = channel.lock()) {
            importLocked(directory, publisherId, versionLabel, preferred);
        } catch (IllegalArgumentException invalid) {
            throw new IOException("Invalid catalogue publication", invalid);
        }
    }

    private void importLocked(Path directory, String publisherId, String versionLabel, Boolean preferred) throws IOException {
        var release = VersionedCatalogueJson.decodeRelease(StrictJson.read(directory.resolve("release.json"), CatalogueIndexLimits.RELEASE_BYTES));
        String archiveName = PackageArchive.filename(release);
        Path source = directory.resolve(archiveName);
        long archiveBytes = Files.size(source);
        if (archiveBytes != release.archiveBytes() || archiveBytes > limits.maximumArchiveBytes()) {
            throw new IOException("Package source size exceeds admission or differs from its release");
        }
        long expandedBytes = PackageArchive.expandedBytes(source, limits);
        try (var reservation = PackageScratch.reserve(root, Math.addExact(archiveBytes, expandedBytes));
                var scratch = PackageScratch.track(root)) {
            importWithScratch(source, release, publisherId, versionLabel, preferred, expandedBytes, reservation, scratch);
        }
    }

    private void importWithScratch(Path source, MapRelease release, String publisherId, String versionLabel, Boolean preferred,
            long expandedBytes, PackageScratch reservation, PackageScratch scratch) throws IOException {
        Path staging = Files.createTempDirectory(root, ".import-");
        try {
            Path archive = staging.resolve(source.getFileName());
            reservation.copy(source, archive, release.archiveBytes(), CatalogueStore::checkInterrupted);
            if (PackageArchive.expandedBytes(archive, limits) != expandedBytes)
                throw new IOException("Package expansion changed during import");
            Path payload = Files.createDirectory(staging.resolve("validated"));
            var manifest = PackageArchive.extract(archive, payload, release, limits, () -> false, ignored -> {}, reservation);
            if (manifest.panorama() != null) {
                var descriptor = manifest.panorama();
                var media = PanoramaManifestCodec.decode(Files.readAllBytes(payload.resolve(descriptor.manifest().path())));
                for (var face : media.faces())
                    putImmutable(payload.resolve(descriptor.root() + face.path()), object("map-media", face.sha256()), scratch);
                putImmutable(payload.resolve(descriptor.manifest().path()), object("map-media", descriptor.reference().contentDigest()), scratch);
            }
            if (release.preview() != null) {
                if (manifest.preview() == null) throw new IOException("Missing preview metadata");
                putImmutable(payload.resolve(release.preview().path()), object("map-previews", release.preview().sha256()), scratch);
            }
            putImmutable(archive, object("map-packages", release.selection().archiveSha256()), scratch);
            String active = activationId();
            List<MapFamily> publishedFamilies;
            List<MapRelease> publishedReleases;
            if (active == null) {
                publishedFamilies = families();
                publishedReleases = releases();
            } else {
                var generation = generation(active);
                publishedFamilies = generation.families(root);
                publishedReleases = generation.releases(root);
            }

            var families = new ArrayList<>(publishedFamilies);
            Path identity=root.resolve("catalogue-id");
            UUID catalogueId;
            if(Files.exists(identity))catalogueId=UUID.fromString(Files.readString(identity).strip());
            else {
                catalogueId = UUID.randomUUID();
                Path id = staging.resolve("catalogue-id");
                scratch.write(id, catalogueId.toString().getBytes(StandardCharsets.US_ASCII));
                putImmutable(id, identity, scratch);
            }
            var key=new MapFamilyKey(catalogueId,publisherId,release.selection().mapId());
            var previous=families.stream().filter(f -> f.key().equals(key)).findFirst().orElse(null);
            var versions=new ArrayList<IndexedMapRelease>(previous==null?List.of():previous.releases());
            var existing=versions.stream().filter(v -> v.release().releaseId().equals(release.releaseId())).findFirst().orElse(null);
            if(existing!=null && !existing.release().equals(release))throw new IOException("Indexed release identity conflict");
            if(existing==null) {
                long sequence=versions.stream().mapToLong(IndexedMapRelease::publicationSequence).max().orElse(0)+1;
                versions.add(new IndexedMapRelease(release,versionLabel==null?"Release "+sequence:versionLabel,sequence,Boolean.TRUE.equals(preferred),expandedBytes));
            } else if(versionLabel!=null || preferred!=null) {
                versions.remove(existing);
                versions.add(new IndexedMapRelease(release,versionLabel==null?existing.versionLabel():versionLabel,existing.publicationSequence(),
                    preferred==null?existing.preferred():preferred,existing.expandedBytes()));
            }
            if(Boolean.TRUE.equals(preferred))versions.replaceAll(v -> !v.release().releaseId().equals(release.releaseId())
                && v.release().compatibility().equals(release.compatibility()) && v.preferred()
                    ? new IndexedMapRelease(v.release(),v.versionLabel(),v.publicationSequence(),false,v.expandedBytes()):v);
            if(previous!=null)families.remove(previous);
            families.add(new MapFamily(key,release.displayName(),versions));
            var candidate = new TreeMap<String, MapRelease>();
            for (var existingRelease : publishedReleases) candidate.put(existingRelease.releaseId(), existingRelease);
            var existingDescriptor = candidate.putIfAbsent(release.releaseId(), release);
            if (existingDescriptor != null && !existingDescriptor.equals(release)) {
                throw new IOException("Immutable catalogue object conflict");
            }

            CatalogueGeneration.validateDescriptors(root, publishedReleases);
            var releases = List.copyOf(candidate.values());
            var snapshot = new CatalogueSnapshot(families, releases);
            Path descriptor = staging.resolve("release.json");
            scratch.write(descriptor, CatalogueIndexEncoding.release(release));
            if (active == null) {
                var baseline = new CatalogueSnapshot(publishedFamilies, publishedReleases);
                activate(staging, writeGeneration(staging, baseline, scratch), scratch);
            }

            putImmutable(descriptor, object("map-releases", release.releaseId()), scratch);
            String activation = writeGeneration(staging, snapshot, scratch);
            publish(staging.resolve("families.json"), root.resolve("families.json"));
            activate(staging, activation, scratch);
        } finally { deleteTree(staging); }
    }

    String activationId() throws IOException {
        Path pointer = root.resolve("active-generation");
        if (!Files.exists(pointer)) return null;
        return PackagePaths.requireHash(new String(CatalogueGeneration.readBounded(pointer, 65), StandardCharsets.US_ASCII).strip());
    }

    CatalogueSnapshot snapshot(String activation) throws IOException {
        return activation == null ? new CatalogueSnapshot(families(), releases()) : generation(activation).load(root);
    }

    private CatalogueGeneration generation(String identity) throws IOException {
        return CatalogueGeneration.read(generationManifest(identity), identity);
    }

    private Path generationManifest(String identity) {
        return root.resolve("generations").resolve(identity + ".manifest");
    }

    private String writeGeneration(Path staging, CatalogueSnapshot snapshot, PackageScratch scratch) throws IOException {
        var generation = new CatalogueGeneration(
            writeGenerationIndex(staging, "families.json", snapshot.familyBytes(), scratch),
            writeGenerationIndex(staging, "releases.json", snapshot.releaseBytes(), scratch));
        Path manifest = staging.resolve("generation.manifest");
        byte[] bytes = generation.encode().getBytes(StandardCharsets.US_ASCII);
        writeStaged(manifest, bytes, scratch);
        String identity = PackageHashes.sha256(bytes);
        putImmutable(manifest, generationManifest(identity), scratch);
        return identity;
    }

    private void activate(Path staging, String identity, PackageScratch scratch) throws IOException {
        Path pointer = staging.resolve("active-generation");
        scratch.write(pointer, (identity + "\n").getBytes(StandardCharsets.US_ASCII));
        publish(pointer, root.resolve("active-generation"));
    }

    private String writeGenerationIndex(Path staging, String name, byte[] bytes, PackageScratch scratch) throws IOException {
        String digest = PackageHashes.sha256(bytes);
        Path path = staging.resolve(name);
        writeStaged(path, bytes, scratch);
        putImmutable(path, root.resolve("generations").resolve(digest + ".index"), scratch);
        return digest;
    }

    private static void publish(Path source, Path target) throws IOException {
        try (var file = FileChannel.open(source, StandardOpenOption.WRITE)) { file.force(true); }
        Files.move(source, target, StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING);
        try (var file = FileChannel.open(target.getParent(), StandardOpenOption.READ)) { file.force(true); }
    }

    private static void writeStaged(Path path, byte[] bytes, PackageScratch scratch) throws IOException {
        scratch.write(path, bytes, StandardOpenOption.CREATE, StandardOpenOption.TRUNCATE_EXISTING, StandardOpenOption.WRITE);
    }

    private static void checkInterrupted() throws IOException {
        if (Thread.currentThread().isInterrupted()) throw new java.io.InterruptedIOException("Package import interrupted");
    }

    private static void putImmutable(Path source, Path target, PackageScratch scratch) throws IOException {
        Files.createDirectories(target.getParent());
        if (Files.exists(target)) {
            if (Files.mismatch(source, target) != -1) throw new IOException("Immutable catalogue object conflict");
            return;
        }
        Path temporary = Files.createTempFile(target.getParent(), ".object-", ".part");
        try {
            scratch.copy(source, temporary, CatalogueStore::checkInterrupted, StandardOpenOption.WRITE);
            try (var channel = FileChannel.open(temporary, StandardOpenOption.WRITE)) { channel.force(true); }
            Files.move(temporary, target, StandardCopyOption.ATOMIC_MOVE);
            try (var channel = FileChannel.open(target.getParent(), StandardOpenOption.READ)) { channel.force(true); }
        } finally { Files.deleteIfExists(temporary); }
    }

    private static void deleteTree(Path root) throws IOException {
        try (var paths = Files.walk(root)) {
            for (Path path : paths.sorted(Comparator.reverseOrder()).toList()) Files.deleteIfExists(path);
        }
    }
}
