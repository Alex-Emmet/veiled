package net.methanium.veiled.hosting.catalogue.archive;

import net.methanium.veiled.hosting.catalogue.json.StrictJson;
import net.methanium.veiled.hosting.catalogue.json.VersionedCatalogueJson;
import net.methanium.veiled.hosting.catalogue.panorama.PanoramaValidator;
import net.methanium.veiled.hosting.catalogue.release.MapPanoramaRef;
import net.methanium.veiled.hosting.catalogue.release.MapRelease;

import java.io.IOException;
import java.nio.file.*;
import java.util.*;
import java.util.function.BooleanSupplier;
import org.apache.commons.compress.archivers.zip.ZipFile;

public final class PackageArchive {
    private PackageArchive() {}

    public static String filename(MapRelease release) { return filename(release.wireVersion()); }
    public static String filename(int releaseVersion) { return releaseVersion == 3 ? "package.vmp" : "package.zip"; }

    public static PackageManifest.Inventory prepareInventory(Path root, PackageLimits limits, PackageHashes.Checkpoint checkpoint)
            throws IOException {
        try (var scratch = PackageScratch.track(root)) {
            return prepareInventory(root, limits, scratch, checkpoint);
        }
    }

    public static PackageManifest.Inventory prepareInventory(Path root, PackageLimits limits, PackageScratch scratch,
            PackageHashes.Checkpoint checkpoint) throws IOException {
        return PackageInventory.write(root, limits, scratch, checkpoint);
    }

    public static PackageHashes.Content writeStreamed(Path root, PackageManifest manifest, Path archive, PackageLimits limits,
            PackageHashes.Checkpoint checkpoint) throws IOException {
        try (var scratch = PackageScratch.track(archive.toAbsolutePath().getParent())) {
            return writeStreamed(root, manifest, archive, limits, scratch, checkpoint);
        }
    }

    public static PackageHashes.Content writeStreamed(Path root, PackageManifest manifest, Path archive, PackageLimits limits,
            PackageScratch scratch, PackageHashes.Checkpoint checkpoint) throws IOException {
        return StreamedPackageArchive.write(root, manifest, archive, limits, scratch, checkpoint);
    }
    /** Includes package.json, which is not part of its own inventory. */
    public static long expandedBytes(Path archive, PackageLimits limits) throws IOException {
        return expandedBytes(archive, limits, () -> false);
    }

    public static long expandedBytes(Path archive, PackageLimits limits, BooleanSupplier cancelled) throws IOException {
        if (Files.size(archive) > limits.maximumArchiveBytes()) throw new IOException("Archive size exceeds deployment limit");
        if (StreamedPackageArchive.matches(archive)) return StreamedPackageArchive.expandedBytes(archive, limits, () -> requireActive(cancelled));
        try (var zip = ZipFile.builder().setPath(archive).get()) {
            return expandedBytes(zip, limits, cancelled);
        }
    }

    private static long expandedBytes(ZipFile zip, PackageLimits limits, BooleanSupplier cancelled) throws IOException {
        long total = 0;
        long count = 0;
        for (var entries = zip.getEntries(); entries.hasMoreElements(); count++) {
            requireActive(cancelled);
            if (count == limits.maximumFiles()) throw new IOException("Archive entry limit");
            var entry = entries.nextElement();
            if (entry.isDirectory()) continue;
            long size = entry.getSize();
            if (size < 0 || size > limits.maximumFileBytes() || size > limits.maximumExpandedBytes() - total) {
                throw new IOException("Archive expansion limit");
            }
            total += size;
        }
        return total;
    }

    /** The caller owns a newly created private staging directory and must remove it on failure. */
    public static PackageManifest extract(Path archive, Path staging, MapRelease release,
            PackageLimits limits, BooleanSupplier cancelled) throws IOException {
        return extract(archive,staging,release,limits,cancelled,ignored -> {});
    }
    public static PackageManifest extract(Path archive,Path staging,MapRelease release,PackageLimits limits,BooleanSupplier cancelled,
            java.util.function.Consumer<PackageWorkPhase> phase) throws IOException {
        return extract(archive, staging, release, limits, cancelled, phase, null);
    }

    public static PackageManifest extract(Path archive, Path staging, MapRelease release, PackageLimits limits,
            BooleanSupplier cancelled, java.util.function.Consumer<PackageWorkPhase> phase, PackageScratch scratch) throws IOException {
        phase.accept(PackageWorkPhase.VERIFYING_ARCHIVE);
        requireActive(cancelled);
        long archiveBytes = Files.size(archive);
        if (archiveBytes > limits.maximumArchiveBytes()) throw new IOException("Archive size exceeds deployment limit");
        if (archiveBytes != release.archiveBytes()) throw new IOException("Archive size mismatch");
        try (var input = Files.newInputStream(archive)) {
            var content = PackageHashes.inspect(input, () -> requireActive(cancelled));
            if (content.byteLength() != archiveBytes || !content.sha256().equals(release.selection().archiveSha256())) {
                throw new IOException("Archive integrity mismatch");
            }
        }
        try (var children = Files.list(staging)) {
            if (children.findAny().isPresent()) throw new IOException("Staging directory is not empty");
        }
        phase.accept(PackageWorkPhase.EXTRACTING);
        if (scratch == null) {
            try (var reservation = PackageScratch.reserve(staging, expandedBytes(archive, limits, cancelled))) {
                extractPayload(archive, staging, release, limits, cancelled, reservation);
            }
        } else {
            extractPayload(archive, staging, release, limits, cancelled, scratch);
        }
        phase.accept(PackageWorkPhase.VALIDATING_CONTENT);
        return validate(staging, release, limits, cancelled);
    }

    private static void extractPayload(Path archive, Path staging, MapRelease release, PackageLimits limits,
            BooleanSupplier cancelled, PackageScratch scratch) throws IOException {
        try {
            if (release.wireVersion() == 3)
                StreamedPackageArchive.extract(archive, staging, limits, scratch, () -> requireActive(cancelled));
            else extractZip(archive, staging, limits, cancelled, scratch);
        } catch (IllegalArgumentException invalid) { throw new IOException("Invalid archive path", invalid); }
    }

    private static void extractZip(Path archive, Path staging, PackageLimits limits, BooleanSupplier cancelled, PackageScratch scratch)
            throws IOException {
        Set<String> names = new HashSet<>();
        Map<String, String> portableNames = new HashMap<>();
        Set<String> regular = new HashSet<>();
        long total = 0;
        try (var zip = ZipFile.builder().setPath(archive).get()) {
            scratch.requireRemaining(expandedBytes(zip, limits, cancelled));
            var entries = zip.getEntries();
            while (entries.hasMoreElements()) {
                requireActive(cancelled);
                var entry = entries.nextElement();
                String name = entry.getName();
                if (entry.isDirectory() && name.endsWith("/")) name = name.substring(0, name.length() - 1);
                PackagePaths.requireCanonical(name);
                int type = entry.getUnixMode() & 0170000;
                if (!zip.canReadEntryData(entry) || entry.isUnixSymlink() || type != 0
                        && type != (entry.isDirectory() ? 0040000 : 0100000)
                        || !names.add(name) || names.size() > limits.maximumFiles()) throw new IOException("Unsupported or duplicate archive entry");
                String[] parts = name.split("/");
                String prefix = "";
                for (int i = 0; i < parts.length; i++) {
                    prefix = prefix.isEmpty() ? parts[i] : prefix + "/" + parts[i];
                    String old = portableNames.putIfAbsent(prefix.toLowerCase(Locale.ROOT), prefix);
                    if (old != null && !old.equals(prefix) || i < parts.length - 1 && regular.contains(prefix)) {
                        throw new IOException("Archive filename collision");
                    }
                }
                Path target = PackagePaths.resolve(staging, name);
                if (entry.isDirectory()) {
                    Files.createDirectories(target);
                    continue;
                }
                regular.add(name);
                if (entry.getSize() < 0 || entry.getSize() > limits.maximumFileBytes()) throw new IOException("Archive file size limit");
                Files.createDirectories(target.getParent());
                long written = 0;
                try (var input = zip.getInputStream(entry); var output = scratch.open(target, StandardOpenOption.CREATE_NEW, StandardOpenOption.WRITE)) {
                    byte[] buffer = new byte[64 * 1024];
                    int read;
                    while ((read = input.read(buffer)) != -1) {
                        requireActive(cancelled);
                        if (read > limits.maximumExpandedBytes() - total || read > entry.getSize() - written) {
                            throw new IOException("Archive expansion limit");
                        }
                        written += read;
                        total += read;
                        output.write(buffer, 0, read);
                    }
                }
                if (written != entry.getSize()) throw new IOException("Archive entry size mismatch");
            }
        }
    }

    public static PackageManifest validate(Path root, MapRelease release, PackageLimits limits) throws IOException {
        return validate(root, release, limits, () -> false);
    }

    public static PackageManifest validate(Path root, MapRelease release, PackageLimits limits,
            BooleanSupplier cancelled) throws IOException {
        requireActive(cancelled);
        try {
            Path descriptor = root.resolve("package.json");
            if (!Files.isRegularFile(descriptor, LinkOption.NOFOLLOW_LINKS)) throw new IOException("Missing package descriptor");
            boolean streamed = release.wireVersion() == 3;
            int limit = streamed ? Math.min(limits.maximumJsonBytes(), StreamedPackageArchive.MAX_ROOT_BYTES) : limits.maximumJsonBytes();
            PackageManifest manifest = VersionedCatalogueJson.decodePackage(StrictJson.read(descriptor, limit));
            if (streamed != (manifest.inventory() != null)) throw new IOException("Package container differs from its release version");
            var selection = release.selection();
            if (!manifest.compatibility().equals(release.compatibility()) || !manifest.mapId().equals(selection.mapId())
                    || !manifest.worldTemplateId().equals(selection.worldTemplateId()) || manifest.metadataRevision() != selection.metadataRevision()
                    || manifest.artifactRevision() != selection.artifactRevision()) throw new IOException("Release identity mismatch");
            if (streamed) StreamedPackageArchive.validate(root, manifest, release, limits, () -> requireActive(cancelled));
            else validateZipInventory(root, manifest, limits, cancelled);
            validateDecorations(root, manifest, release, limits, cancelled);
            return manifest;
        } catch (IllegalArgumentException invalid) { throw new IOException("Invalid package inventory", invalid); }
    }

    private static void validateZipInventory(Path root, PackageManifest manifest, PackageLimits limits,
            BooleanSupplier cancelled) throws IOException {
        if (manifest.files().size() > limits.maximumFiles()) throw new IOException("Inventory count limit");
        Map<String, PackageFile> expected = new HashMap<>();
        for (var file : manifest.files()) expected.put(file.path(), file);
        long total = 0;
        try (var paths = new PackageFileWalker(root, limits.maximumFiles(), () -> requireActive(cancelled))) {
            for (Path path; (path = paths.next()) != null;) {
                String name = PackagePaths.relative(root, path);
                long bytes = Files.size(path);
                if (bytes > limits.maximumFileBytes() || bytes > limits.maximumExpandedBytes() - total) throw new IOException("Package size limit");
                total += bytes;
                if (name.equals("package.json")) continue;
                PackageFile file = expected.remove(name);
                if (file == null || file.bytes() != bytes) throw new IOException("Inventory size mismatch: " + name);
                try (var input = Files.newInputStream(path)) {
                    var content = PackageHashes.inspect(input, () -> requireActive(cancelled));
                    if (content.byteLength() != bytes || !content.sha256().equals(file.sha256())) {
                        throw new IOException("Inventory integrity mismatch: " + name);
                    }
                }
            }
        }
        if (!expected.isEmpty()) throw new IOException("Missing inventory files");
    }

    private static void validateDecorations(Path root, PackageManifest manifest, MapRelease release, PackageLimits limits,
            BooleanSupplier cancelled) throws IOException {
        if (release.preview() != null && (manifest.preview() == null || !release.preview().path().equals(manifest.preview().path())
                || !contains(root, manifest, release.preview(), cancelled))
                || (release.preview() == null) != (manifest.preview() == null)) throw new IOException("Release preview mismatch");
        if (!java.util.Objects.equals(release.panorama(), manifest.panorama())) throw new IOException("Release panorama mismatch");
        var definition = StrictJson.read(root.resolve(manifest.definitionPath()), limits.maximumJsonBytes());
        var cartography = CartographyArchiveRef.read(definition);
        if ((cartography != null) != (manifest.compatibility().mapSchema() == CartographyArchiveRef.MAP_SCHEMA)
                || cartography != null && !contains(root, manifest, cartography.packageFile(manifest.definitionPath()), cancelled)) {
            throw new IOException("Map cartography archive reference mismatch");
        }
        if (cartography != null) {
            cartography.verifyFormat(root.resolve(cartography.packageFile(manifest.definitionPath()).path()));
        }
        if (manifest.preview() != null && manifest.preview().paged()) {
            var preview = CartographyPreviewPages.read(root.resolve(manifest.preview().path()));
            if (!preview.archive().equals(cartography) || !preview.mapId().equals(manifest.mapId())
                    || preview.metadataRevision() != manifest.metadataRevision() || preview.artifactRevision() != manifest.artifactRevision()
                    || !preview.initialPageId().equals(manifest.preview().initialPageId())) {
                throw new IOException("Paged preview does not describe the packaged map");
            }
            Path archive = root.resolve(cartography.packageFile(manifest.definitionPath()).path());
            CartographyPreviewPages.validate(archive, root.resolve(CartographyPreviewPages.TREE_PATH), preview,
                () -> requireActive(cancelled));
        }
        MapPanoramaRef reference = definition.has("panorama") && !definition.get("panorama").isJsonNull()
            ? StrictJson.decode(definition.getAsJsonObject("panorama"), MapPanoramaRef.class) : null;
        if (!java.util.Objects.equals(reference, manifest.panorama() == null ? null : manifest.panorama().reference()))
            throw new IOException("Map panorama reference mismatch");
        if (manifest.panorama() != null) {
            var descriptor = manifest.panorama();
            var media = PanoramaValidator.validate(root.resolve(descriptor.root()), descriptor.reference().contentDigest());
            for (var face : media.faces()) if (!contains(root, manifest,
                    new PackageFile(descriptor.root() + face.path(), face.bytes(), face.sha256()), cancelled))
                throw new IOException("Panorama face inventory mismatch");
        }
    }

    private static boolean contains(Path root, PackageManifest manifest, PackageFile expected, BooleanSupplier cancelled) throws IOException {
        if (manifest.inventory() == null) return manifest.files().contains(expected);
        Path file = PackagePaths.resolve(root, expected.path());
        if (!Files.isRegularFile(file, LinkOption.NOFOLLOW_LINKS) || Files.size(file) != expected.bytes()) return false;
        try (var input = Files.newInputStream(file, LinkOption.NOFOLLOW_LINKS)) {
            var content = PackageHashes.inspect(input, () -> requireActive(cancelled));
            return content.byteLength() == expected.bytes() && content.sha256().equals(expected.sha256());
        }
    }
    private static void requireActive(BooleanSupplier cancelled) throws IOException {
        if (cancelled.getAsBoolean()) throw new java.util.concurrent.CancellationException("Package installation cancelled");
        if (Thread.currentThread().isInterrupted()) throw new java.io.InterruptedIOException("Package operation interrupted");
    }
}
