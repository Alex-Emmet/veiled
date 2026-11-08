package net.methanium.veiled.relay;

import java.io.IOException;
import java.nio.channels.FileChannel;
import java.nio.file.*;
import java.util.*;
import net.methanium.veiled.hosting.catalogue.*;

public final class CatalogueStore {
    private final Path root;

    public CatalogueStore(Path root) { this.root = root.toAbsolutePath().normalize(); }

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
        Files.createDirectories(root);
        try (var channel = FileChannel.open(root.resolve(".publisher.lock"), StandardOpenOption.CREATE, StandardOpenOption.WRITE);
                var lock = channel.lock()) {
            importLocked(directory);
        }
    }

    private void importLocked(Path directory) throws IOException {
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
