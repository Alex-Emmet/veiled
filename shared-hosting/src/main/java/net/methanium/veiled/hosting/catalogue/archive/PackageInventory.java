package net.methanium.veiled.hosting.catalogue.archive;

import java.io.*;
import java.nio.charset.StandardCharsets;
import java.nio.file.*;
import java.security.DigestInputStream;
import java.security.DigestOutputStream;
import java.security.MessageDigest;
import java.util.Comparator;
import java.util.HexFormat;

final class PackageInventory {
    private static final int SHA_BYTES = 32;
    private static final int MAX_PATH_BYTES = 512;
    private static final Comparator<String> ORDER = PackageInventory::comparePaths;

    private PackageInventory() {}

    static PackageManifest.Inventory write(Path root, PackageLimits limits, PackageScratch scratch, PackageHashes.Checkpoint checkpoint)
            throws IOException {
        Path inventory = root.resolve(PackageManifest.INVENTORY_PATH);
        long count = 0;
        long bytes = 0;
        long inventoryBytes = 0;
        var digest = PackageHashes.sha256Digest();
        try (var index = new SortedPathInventory(ORDER, checkpoint);
                var names = files(root, index, limits, checkpoint);
                var output = new DataOutputStream(new BufferedOutputStream(new DigestOutputStream(
                    scratch.open(inventory), digest)))) {
            for (String name; (name = names.next()) != null;) {
                var content = inspect(root.resolve(name), checkpoint);
                byte[] path = name.getBytes(StandardCharsets.US_ASCII);
                long recordBytes = Short.BYTES + path.length + Long.BYTES + SHA_BYTES;
                if (count >= limits.maximumFiles() - 2 || recordBytes > limits.maximumFileBytes() - inventoryBytes
                        || recordBytes > limits.maximumExpandedBytes() - bytes - inventoryBytes
                        || content.byteLength() > limits.maximumFileBytes()
                        || content.byteLength() > limits.maximumExpandedBytes() - bytes - inventoryBytes - recordBytes)
                    throw new IOException("Package payload exceeds deployment limit");
                inventoryBytes += recordBytes;
                bytes += content.byteLength();
                count = Math.incrementExact(count);
                output.writeShort(path.length);
                output.write(path);
                output.writeLong(content.byteLength());
                output.write(HexFormat.of().parseHex(content.sha256()));
            }
        }
        return new PackageManifest.Inventory(count, Files.size(inventory), HexFormat.of().formatHex(digest.digest()), bytes);
    }

    static SortedPathInventory.Cursor files(Path root, SortedPathInventory index, PackageLimits limits,
            PackageHashes.Checkpoint checkpoint) throws IOException {
        try (var paths = new PackageFileWalker(root, limits.maximumFiles(), checkpoint)) {
            for (Path path; (path = paths.next()) != null;) {
                String name = PackagePaths.relative(root, path);
                if (!name.equals("package.json") && !name.equals(PackageManifest.INVENTORY_PATH)) index.add(name);
            }
            return index.finish();
        }
    }

    static void validate(Path root, PackageManifest manifest, PackageLimits limits, MessageDigest archiveDigest,
            PackageHashes.Checkpoint checkpoint) throws IOException {
        try (var index = new SortedPathInventory(ORDER, checkpoint);
                var names = files(root, index, limits, checkpoint);
                var records = new Records(root, manifest, limits)) {
            for (PackageFile entry; (entry = records.next()) != null;) {
                checkpoint.check();
                String present = names.next();
                if (!entry.path().equals(present)) throw new IOException("Package inventory differs from extracted files");
                PackageHashes.Content content;
                try (var file = Files.newInputStream(PackagePaths.resolve(root, present), LinkOption.NOFOLLOW_LINKS);
                        var authenticated = new DigestInputStream(file, archiveDigest)) {
                    content = PackageHashes.inspect(authenticated, checkpoint);
                }
                if (entry.bytes() != content.byteLength() || !entry.sha256().equals(content.sha256()))
                    throw new IOException("Package content differs from inventory: " + present);
            }
            if (names.next() != null) throw new IOException("Package has undeclared files");
        }
    }

    private static PackageHashes.Content inspect(Path file, PackageHashes.Checkpoint checkpoint) throws IOException {
        try (var input = Files.newInputStream(file, LinkOption.NOFOLLOW_LINKS)) {
            return PackageHashes.inspect(input, checkpoint);
        }
    }

    private static int comparePaths(String first, String second) {
        return first.replace('/', '\0').compareToIgnoreCase(second.replace('/', '\0'));
    }

    private static void requireNextPath(String previous, String next) throws IOException {
        if (previous == null) return;
        if (comparePaths(previous, next) >= 0) throw new IOException("Unordered or colliding package inventory paths");
        String[] before = previous.split("/");
        String[] after = next.split("/");
        for (int i = 0; i < Math.min(before.length, after.length); i++) {
            if (!before[i].equalsIgnoreCase(after[i])) return;
            if (!before[i].equals(after[i])) throw new IOException("Package directory case collision");
        }
        throw new IOException("Package path is both a file and a directory");
    }

    static final class Records implements AutoCloseable {
        private final PackageManifest.Inventory expected;
        private final PackageLimits limits;
        private final DataInputStream input;
        private final java.security.MessageDigest digest = PackageHashes.sha256Digest();
        private final PackageMembership membership;
        private String previous;
        private long count, bytes;
        private boolean finished;

        Records(Path root, PackageManifest manifest, PackageLimits limits) throws IOException {
            this.expected = manifest.inventory();
            this.limits = limits;
            membership = new PackageMembership(manifest);
            Path path = root.resolve(PackageManifest.INVENTORY_PATH);
            if (!Files.isRegularFile(path, LinkOption.NOFOLLOW_LINKS) || Files.size(path) != expected.bytes())
                throw new IOException("Package inventory length mismatch");
            input = new DataInputStream(new DigestInputStream(new BufferedInputStream(
                Files.newInputStream(path, LinkOption.NOFOLLOW_LINKS)), digest));
        }

        PackageFile next() throws IOException {
            if (finished) return null;
            if (count == expected.records()) {
                finished = true;
                if (input.read() != -1 || bytes != expected.payloadBytes() || !HexFormat.of().formatHex(digest.digest()).equals(expected.sha256()))
                    throw new IOException("Package inventory count or checksum mismatch");
                membership.finish();
                return null;
            }
            int pathLength = input.readUnsignedShort();
            if (pathLength == 0 || pathLength > MAX_PATH_BYTES) throw new IOException("Invalid package inventory path length");
            byte[] path = input.readNBytes(pathLength);
            if (path.length != pathLength) throw new EOFException("Truncated package inventory path");
            String name = new String(path, StandardCharsets.US_ASCII);
            long length = input.readLong();
            byte[] hash = input.readNBytes(SHA_BYTES);
            if (hash.length != SHA_BYTES || length < 0 || length > limits.maximumFileBytes() || length > expected.payloadBytes() - bytes)
                throw new IOException("Invalid package inventory entry length");
            var entry = new PackageFile(name, length, HexFormat.of().formatHex(hash));
            requireNextPath(previous, name);
            membership.add(entry);
            previous = name;
            count++;
            bytes += length;
            return entry;
        }

        @Override public void close() throws IOException { input.close(); }
    }
}
