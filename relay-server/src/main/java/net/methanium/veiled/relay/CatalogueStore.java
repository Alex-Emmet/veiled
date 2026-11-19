package net.methanium.veiled.relay;

import net.methanium.veiled.hosting.catalogue.archive.PackageArchive;
import net.methanium.veiled.hosting.catalogue.archive.PackageLimits;
import net.methanium.veiled.hosting.catalogue.archive.PackagePaths;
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
import java.nio.file.*;
import java.util.*;
import net.methanium.veiled.hosting.catalogue.*;

public final class CatalogueStore {
    private final Path root;

    public CatalogueStore(Path root) { this.root = root.toAbsolutePath().normalize(); }

    public List<MapFamily> families() throws IOException {
        Path index=root.resolve("families.json");
        return Files.exists(index)?MapFamilyJson.decode(StrictJson.read(index,8*1024*1024)):List.of();
    }

    public List<MapRelease> releases() throws IOException {
        Path directory = root.resolve("releases");
        if (!Files.isDirectory(directory)) return List.of();
        var result = new ArrayList<MapRelease>();
        try (var paths = Files.list(directory)) {
            for (Path path : paths.filter(file -> file.getFileName().toString().matches("[a-z0-9_-]+\\.json")).sorted().toList()) {
                var release = VersionedCatalogueJson.decodeRelease(StrictJson.read(path, 128 * 1024));
                if (!path.getFileName().toString().equals(release.releaseId() + ".json")) throw new IOException("Release identity mismatch");
                result.add(release);
                if (result.size() > 10_000) throw new IOException("Catalogue count limit");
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
        importRelease(directory,"operator",null,null);
    }
    public void importRelease(Path directory,String publisherId,String versionLabel,Boolean preferred) throws IOException {
        Files.createDirectories(root);
        try (var channel = FileChannel.open(root.resolve(".publisher.lock"), StandardOpenOption.CREATE, StandardOpenOption.WRITE);
                var lock = channel.lock()) {
            importLocked(directory,publisherId,versionLabel,preferred);
        }
    }

    private void importLocked(Path directory,String publisherId,String versionLabel,Boolean preferred) throws IOException {
        var release = VersionedCatalogueJson.decodeRelease(StrictJson.read(directory.resolve("release.json"), 128 * 1024));
        Path staging = Files.createTempDirectory(root, ".import-");
        try {
            Path archive = staging.resolve("package.zip");
            Files.copy(directory.resolve("package.zip"), archive);
            Path payload = Files.createDirectory(staging.resolve("validated"));
            var manifest = PackageArchive.extract(archive, payload, release, PackageLimits.DEFAULT, () -> false);
            if (manifest.panorama() != null) {
                var descriptor = manifest.panorama();
                var media = PanoramaManifestCodec.decode(Files.readAllBytes(payload.resolve(descriptor.manifest().path())));
                for (var face : media.faces()) putImmutable(payload.resolve(descriptor.root() + face.path()), object("map-media", face.sha256()));
                putImmutable(payload.resolve(descriptor.manifest().path()), object("map-media", descriptor.reference().contentDigest()));
            }
            if (release.preview() != null) {
                if (manifest.preview() == null) throw new IOException("Missing preview metadata");
                putImmutable(payload.resolve(release.preview().path()), object("map-previews", release.preview().sha256()));
            }
            putImmutable(archive, object("map-packages", release.selection().archiveSha256()));
            Path descriptor = staging.resolve("release.json");
            Files.writeString(descriptor, StrictJson.GSON.toJson(VersionedCatalogueJson.releaseJson(release)));
            // Publishing the descriptor last makes only complete releases visible to readers.
            putImmutable(descriptor, object("map-releases", release.releaseId()));
            var families=new ArrayList<>(families());
            Path identity=root.resolve("catalogue-id");
            UUID catalogueId;
            if(Files.exists(identity))catalogueId=UUID.fromString(Files.readString(identity).strip());
            else {
                catalogueId=UUID.randomUUID();Path id=staging.resolve("catalogue-id");Files.writeString(id,catalogueId.toString());putImmutable(id,identity);
            }
            var key=new MapFamilyKey(catalogueId,publisherId,release.selection().mapId());
            var previous=families.stream().filter(f -> f.key().equals(key)).findFirst().orElse(null);
            var versions=new ArrayList<IndexedMapRelease>(previous==null?List.of():previous.releases());
            var existing=versions.stream().filter(v -> v.release().releaseId().equals(release.releaseId())).findFirst().orElse(null);
            if(existing!=null && !existing.release().equals(release))throw new IOException("Indexed release identity conflict");
            if(existing==null) {
                long expanded=PackageArchive.expandedBytes(archive,PackageLimits.DEFAULT);
                long sequence=versions.stream().mapToLong(IndexedMapRelease::publicationSequence).max().orElse(0)+1;
                versions.add(new IndexedMapRelease(release,versionLabel==null?"Release "+sequence:versionLabel,sequence,Boolean.TRUE.equals(preferred),expanded));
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
            Path index=staging.resolve("families.json");Files.writeString(index,StrictJson.GSON.toJson(MapFamilyJson.encode(families)));
            try(var file=FileChannel.open(index,StandardOpenOption.WRITE)){file.force(true);}
            Files.move(index,root.resolve("families.json"),StandardCopyOption.ATOMIC_MOVE,StandardCopyOption.REPLACE_EXISTING);
            try(var file=FileChannel.open(root,StandardOpenOption.READ)){file.force(true);}
        } finally { deleteTree(staging); }
    }

    private static void putImmutable(Path source, Path target) throws IOException {
        Files.createDirectories(target.getParent());
        if (Files.exists(target)) {
            if (Files.mismatch(source, target) != -1) throw new IOException("Immutable catalogue object conflict");
            return;
        }
        Path temporary = Files.createTempFile(target.getParent(), ".object-", ".part");
        try {
            Files.copy(source, temporary, StandardCopyOption.REPLACE_EXISTING);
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
