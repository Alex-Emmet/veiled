package net.methanium.veiled.hosting.catalogue.archive;

import net.methanium.veiled.hosting.catalogue.json.StrictJson;
import net.methanium.veiled.hosting.catalogue.json.VersionedCatalogueJson;
import net.methanium.veiled.hosting.catalogue.release.MapRelease;

import java.io.*;
import java.nio.file.*;
import java.security.DigestOutputStream;
import java.util.HexFormat;

final class StreamedPackageArchive {
    private static final long MAGIC = 0x5645494c504b4733L;
    private static final int HEADER_BYTES = Long.BYTES + Integer.BYTES;
    static final int MAX_ROOT_BYTES = 64 * 1024;

    private record Root(byte[] json, PackageManifest manifest, long expanded) {}

    private StreamedPackageArchive() {}

    static boolean matches(Path archive) throws IOException {
        try (var input = open(archive)) {
            return Files.size(archive) >= Long.BYTES && input.readLong() == MAGIC;
        }
    }

    static long expandedBytes(Path archive, PackageLimits limits, PackageHashes.Checkpoint checkpoint) throws IOException {
        try (var input = open(archive)) {
            checkpoint.check();
            return readRoot(input, Files.size(archive), limits).expanded();
        }
    }

    static PackageHashes.Content write(Path root, PackageManifest manifest, Path archive, PackageLimits limits,
            PackageScratch scratch, PackageHashes.Checkpoint checkpoint) throws IOException {
        Path descriptor = root.resolve("package.json");
        long rootBytes = Files.size(descriptor);
        long expanded = expanded(manifest, rootBytes, limits);
        long archiveBytes = archiveBytes(expanded, limits);
        scratch.requireRemaining(archiveBytes);
        var digest = PackageHashes.sha256Digest();
        byte[] buffer = new byte[64 * 1024];
        try (var records = new PackageInventory.Records(root, manifest, limits);
                var output = new DataOutputStream(new BufferedOutputStream(new DigestOutputStream(
                    scratch.open(archive), digest)))) {
            writePrefix(root, manifest, output, rootBytes, buffer, checkpoint);
            for (PackageFile entry; (entry = records.next()) != null;) {
                writeFile(PackagePaths.resolve(root, entry.path()), output, entry.bytes(), buffer, checkpoint);
            }
        }
        return new PackageHashes.Content(archiveBytes, HexFormat.of().formatHex(digest.digest()));
    }

    static void validate(Path root, PackageManifest manifest, MapRelease release, PackageLimits limits,
            PackageHashes.Checkpoint checkpoint) throws IOException {
        long rootBytes = Files.size(root.resolve("package.json"));
        long expanded = expanded(manifest, rootBytes, limits);
        if (archiveBytes(expanded, limits) != release.archiveBytes()) throw new IOException("Streamed package length differs from release");
        var digest = PackageHashes.sha256Digest();
        try (var output = new DataOutputStream(new DigestOutputStream(OutputStream.nullOutputStream(), digest))) {
            writePrefix(root, manifest, output, rootBytes, new byte[64 * 1024], checkpoint);
        }
        PackageInventory.validate(root, manifest, limits, digest, checkpoint);
        if (!HexFormat.of().formatHex(digest.digest()).equals(release.selection().archiveSha256()))
            throw new IOException("Streamed package differs from the authenticated release");
    }

    private static void writePrefix(Path root, PackageManifest manifest, DataOutputStream output, long rootBytes, byte[] buffer,
            PackageHashes.Checkpoint checkpoint) throws IOException {
        output.writeLong(MAGIC);
        output.writeInt(Math.toIntExact(rootBytes));
        writeFile(root.resolve("package.json"), output, rootBytes, buffer, checkpoint);
        writeFile(root.resolve(PackageManifest.INVENTORY_PATH), output, manifest.inventory().bytes(), buffer, checkpoint);
    }

    static void extract(Path archive, Path staging, PackageLimits limits, PackageScratch scratch,
            PackageHashes.Checkpoint checkpoint) throws IOException {
        byte[] buffer = new byte[64 * 1024];
        try (var input = open(archive)) {
            var root = readRoot(input, Files.size(archive), limits);
            scratch.requireRemaining(root.expanded());
            checkpoint.check();
            scratch.write(staging.resolve("package.json"), root.json(), StandardOpenOption.CREATE_NEW, StandardOpenOption.WRITE);
            writeStaged(input, staging.resolve(PackageManifest.INVENTORY_PATH), root.manifest().inventory().bytes(), buffer, scratch, checkpoint);
            try (var records = new PackageInventory.Records(staging, root.manifest(), limits)) {
                for (PackageFile entry; (entry = records.next()) != null;) {
                    var target = PackagePaths.resolve(staging, entry.path());
                    Files.createDirectories(target.getParent());
                    writeStaged(input, target, entry.bytes(), buffer, scratch, checkpoint);
                }
            }
            if (input.read() != -1) throw new IOException("Unexpected package archive trailer");
        }
    }

    static long expanded(PackageManifest manifest, long rootBytes, PackageLimits limits) throws IOException {
        if (manifest.inventory() == null) throw new IOException("Missing streamed inventory");
        var inventory = manifest.inventory();
        if (rootBytes < 1 || rootBytes > Math.min(limits.maximumJsonBytes(), MAX_ROOT_BYTES)
                || rootBytes > limits.maximumFileBytes() || inventory.bytes() > limits.maximumFileBytes()
                || inventory.records() > limits.maximumFiles() - 2L
                || rootBytes > limits.maximumExpandedBytes() || inventory.bytes() > limits.maximumExpandedBytes() - rootBytes
                || inventory.payloadBytes() > limits.maximumExpandedBytes() - rootBytes - inventory.bytes()) {
            throw new IOException("Streamed package exceeds deployment limits");
        }
        return rootBytes + inventory.bytes() + inventory.payloadBytes();
    }

    private static Root readRoot(DataInputStream input, long declaredBytes, PackageLimits limits) throws IOException {
        if (input.readLong() != MAGIC) throw new IOException("Unsupported streamed package archive");
        int size = input.readInt();
        if (size <= 0 || size > Math.min(limits.maximumJsonBytes(), MAX_ROOT_BYTES)) throw new IOException("Streamed package root size limit");
        byte[] json = input.readNBytes(size);
        if (json.length != size) throw new EOFException("Truncated streamed package root");
        var manifest = VersionedCatalogueJson.decodePackage(StrictJson.parse(json));
        long expanded = expanded(manifest, size, limits);
        if (archiveBytes(expanded, limits) != declaredBytes) throw new IOException("Streamed package archive length mismatch");
        return new Root(json, manifest, expanded);
    }

    private static long archiveBytes(long expanded, PackageLimits limits) throws IOException {
        if (expanded > limits.maximumArchiveBytes() - HEADER_BYTES) throw new IOException("Streamed package exceeds archive byte limit");
        return expanded + HEADER_BYTES;
    }

    private static DataInputStream open(Path archive) throws IOException {
        return new DataInputStream(new BufferedInputStream(Files.newInputStream(archive, LinkOption.NOFOLLOW_LINKS)));
    }

    private static void writeFile(Path source, OutputStream archive, long size, byte[] buffer,
            PackageHashes.Checkpoint checkpoint) throws IOException {
        try (var input = Files.newInputStream(source, LinkOption.NOFOLLOW_LINKS)) {
            copy(input, archive, size, buffer, checkpoint);
            if (input.read() != -1) throw new IOException("Package file changed while archiving");
        }
    }

    private static void writeStaged(InputStream archive, Path target, long size, byte[] buffer, PackageScratch scratch,
            PackageHashes.Checkpoint checkpoint) throws IOException {
        try (var output = scratch.open(target, StandardOpenOption.CREATE_NEW, StandardOpenOption.WRITE)) {
            copy(archive, output, size, buffer, checkpoint);
        }
    }

    private static void copy(InputStream source, OutputStream target, long remaining, byte[] buffer,
            PackageHashes.Checkpoint checkpoint) throws IOException {
        checkpoint.check();
        while (remaining > 0) {
            int count = source.read(buffer, 0, (int) Math.min(remaining, buffer.length));
            if (count < 0) throw new EOFException("Truncated package entry");
            checkpoint.check();
            target.write(buffer, 0, count);
            remaining -= count;
        }
    }
}
