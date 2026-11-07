package net.methanium.veiled.hosting.catalogue;

import java.io.IOException;
import java.nio.file.*;
import java.util.*;
import java.util.function.BooleanSupplier;
import org.apache.commons.compress.archivers.zip.ZipFile;

public final class PackageArchive {
    private PackageArchive() {}

    /** The caller owns a newly created private staging directory and must remove it on failure. */
    public static PackageManifest extract(Path archive, Path staging, MapRelease release,
            PackageLimits limits, BooleanSupplier cancelled) throws IOException {
        if (Files.size(archive) != release.archiveBytes() || Files.size(archive) > limits.maximumArchiveBytes()
                || !PackageHashes.sha256(archive).equals(release.selection().archiveSha256())) throw new IOException("Archive integrity mismatch");
        try (var children = Files.list(staging)) {
            if (children.findAny().isPresent()) throw new IOException("Staging directory is not empty");
        }
        Set<String> names = new HashSet<>();
        Map<String, String> portableNames = new HashMap<>();
        Set<String> regular = new HashSet<>();
        long total = 0;
        try (var zip = ZipFile.builder().setPath(archive).get()) {
            var entries = zip.getEntries();
            while (entries.hasMoreElements()) {
                if (cancelled.getAsBoolean()) throw new java.util.concurrent.CancellationException("Package installation cancelled");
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
                try (var input = zip.getInputStream(entry); var output = Files.newOutputStream(target, StandardOpenOption.CREATE_NEW)) {
                    byte[] buffer = new byte[64 * 1024];
                    int read;
                    while ((read = input.read(buffer)) != -1) {
                        if (cancelled.getAsBoolean()) throw new java.util.concurrent.CancellationException("Package installation cancelled");
                        if (read > limits.maximumExpandedBytes() - total || read > limits.maximumFileBytes() - written) {
                            throw new IOException("Archive expansion limit");
                        }
                        written += read;
                        total += read;
                        output.write(buffer, 0, read);
                    }
                }
                if (written != entry.getSize()) throw new IOException("Archive entry size mismatch");
            }
        } catch (IllegalArgumentException invalid) { throw new IOException("Invalid archive path", invalid); }
        return validate(staging, release, limits);
    }

    public static PackageManifest validate(Path root, MapRelease release, PackageLimits limits) throws IOException {
        try {
            PackageManifest manifest = StrictJson.decode(StrictJson.read(root.resolve("package.json"), limits.maximumJsonBytes()), PackageManifest.class);
            var selection = release.selection();
            if (!manifest.compatibility().equals(release.compatibility()) || !manifest.mapId().equals(selection.mapId())
                    || !manifest.worldTemplateId().equals(selection.worldTemplateId()) || manifest.metadataRevision() != selection.metadataRevision()
                    || manifest.artifactRevision() != selection.artifactRevision()) throw new IOException("Release identity mismatch");
            if (manifest.files().size() > limits.maximumFiles()) throw new IOException("Inventory count limit");
            Map<String, PackageFile> expected = new HashMap<>();
            for (var file : manifest.files()) expected.put(file.path(), file);
            long total = 0;
            int count = 0;
            try (var paths = Files.walk(root)) {
                for (Path path : (Iterable<Path>) paths::iterator) {
                    if (Files.isSymbolicLink(path)) throw new IOException("Symlink in package");
                    if (Files.isDirectory(path, LinkOption.NOFOLLOW_LINKS)) continue;
                    if (!Files.isRegularFile(path, LinkOption.NOFOLLOW_LINKS)) throw new IOException("Nonregular package entry");
                    if (++count > limits.maximumFiles()) throw new IOException("Package file count limit");
                    String name = PackagePaths.relative(root, path);
                    long bytes = Files.size(path);
                    if (bytes > limits.maximumFileBytes() || bytes > limits.maximumExpandedBytes() - total) throw new IOException("Package size limit");
                    total += bytes;
                    if (name.equals("package.json")) continue;
                    PackageFile file = expected.remove(name);
                    if (file == null || file.bytes() != bytes || !PackageHashes.sha256(path).equals(file.sha256())) {
                        throw new IOException("Inventory integrity mismatch: " + name);
                    }
                }
            }
            if (!expected.isEmpty()) throw new IOException("Missing inventory files");
            if (release.preview() != null && !manifest.files().contains(release.preview())
                    || (release.preview() == null) != (manifest.preview() == null)) throw new IOException("Release preview mismatch");
            return manifest;
        } catch (IllegalArgumentException invalid) { throw new IOException("Invalid package inventory", invalid); }
    }
}
