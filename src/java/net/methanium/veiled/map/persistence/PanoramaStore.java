package net.methanium.veiled.map.persistence;

import net.methanium.veiled.hosting.catalogue.archive.PackageHashes;
import net.methanium.veiled.hosting.catalogue.archive.PackagePaths;
import net.methanium.veiled.hosting.catalogue.panorama.PanoramaLimits;
import net.methanium.veiled.hosting.catalogue.panorama.PanoramaManifest;
import net.methanium.veiled.hosting.catalogue.panorama.PanoramaValidator;

import java.io.IOException;
import java.nio.file.*;
import net.methanium.veiled.hosting.catalogue.*;
import net.methanium.veiled.infrastructure.world.storage.DurableFiles;
import net.methanium.veiled.infrastructure.world.storage.FileTreeOps;

/** Immutable media is retained, including unreferenced assets needed by undo or recovery. */
public final class PanoramaStore {
    public static final class VerifiedPanorama {
        private final Path root;
        private final String digest;
        private final PanoramaManifest manifest;
        private VerifiedPanorama(Path root, String digest, PanoramaManifest manifest) {
            this.root = root; this.digest = digest; this.manifest = manifest;
        }
        public Path root() { return root; }
        public String contentDigest() { return digest; }
        public PanoramaManifest manifest() { return manifest; }
    }

    private final Path root;
    public PanoramaStore(Path root) { this.root = root.toAbsolutePath().normalize(); }
    public Path assetPath(String digest) { return root.resolve(PackagePaths.requireHash(digest)); }

    public VerifiedPanorama require(String digest) throws IOException {
        PackagePaths.requireHash(digest);
        Path asset = root.resolve(digest);
        return new VerifiedPanorama(asset, digest, PanoramaValidator.validate(asset, digest));
    }

    /** Copy untrusted input into same-filesystem private staging before validating and promoting it. */
    public VerifiedPanorama commit(Path input) throws IOException {
        DurableFiles.createDirectories(root);
        Path staged = Files.createTempDirectory(root, ".panorama-");
        try {
            // Bound the copy before image validation. Only canonical files may enter staging.
            var allowed = new java.util.HashSet<String>(); allowed.add("manifest.json");
            for (var face : PanoramaManifest.FACE_ORDER) allowed.add("faces/" + face.toLowerCase(java.util.Locale.ROOT) + ".png");
            long total = 0;
            try (var paths = Files.walk(input)) {
                for (var path : (Iterable<Path>) paths::iterator) {
                    if (Files.isSymbolicLink(path)) throw new IOException("Symlink in panorama input");
                    if (path.equals(input) || path.equals(input.resolve("faces")) && Files.isDirectory(path)) continue;
                    String name = PackagePaths.relative(input, path);
                    if (!Files.isRegularFile(path, LinkOption.NOFOLLOW_LINKS) || !allowed.remove(name)) throw new IOException("Unexpected panorama input");
                    long limit = name.equals("manifest.json") ? PanoramaLimits.MAX_MANIFEST_BYTES : PanoramaLimits.MAX_FACE_BYTES;
                    if (Files.size(path) > limit) throw new IOException("Panorama input byte limit");
                    Path destination = staged.resolve(name); Files.createDirectories(destination.getParent());
                    try (var source = Files.newInputStream(path); var output = Files.newOutputStream(destination, StandardOpenOption.CREATE_NEW)) {
                        byte[] buffer = new byte[64 * 1024]; long bytes = 0; int read;
                        while ((read = source.read(buffer)) != -1) {
                            bytes += read; total += read;
                            if (bytes > limit || total > PanoramaLimits.MAX_ASSET_BYTES) throw new IOException("Panorama input byte limit");
                            output.write(buffer, 0, read);
                        }
                    }
                }
            }
            if (!allowed.isEmpty()) throw new IOException("Missing panorama input");
            String digest = PackageHashes.sha256(staged.resolve("manifest.json"));
            var manifest = PanoramaValidator.validate(staged, digest);
            Path destination = root.resolve(digest);
            if (Files.exists(destination)) return require(digest);
            DurableFiles.forceTree(staged);
            Files.move(staged, destination, StandardCopyOption.ATOMIC_MOVE);
            DurableFiles.forceDirectory(root);
            return new VerifiedPanorama(destination, digest, manifest);
        } finally { FileTreeOps.deleteTree(staged); }
    }
}
