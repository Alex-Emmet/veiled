package net.methanium.veiled.hosting.catalogue.archive;

import static net.methanium.veiled.hosting.catalogue.archive.PackageHashes.merkleBranch;
import static net.methanium.veiled.hosting.catalogue.archive.PackageHashes.merkleLeaf;

import java.io.BufferedInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.RandomAccessFile;
import java.nio.file.Files;
import java.nio.file.LinkOption;
import java.nio.file.Path;
import java.util.Arrays;
import java.util.HexFormat;
import net.methanium.veiled.hosting.catalogue.json.StrictJson;

public final class CartographyPreviewPages {
    public static final String FORMAT = "veiled-cartography-preview-pages-v1";
    public static final String ROOT_PATH = "preview/cartography.index";
    public static final String TREE_PATH = "preview/cartography.pages";
    public static final int BLOCK_BYTES = 64 * 1024;
    public static final int ROOT_BYTES = 1_024;
    private static final int MAX_LEAVES = 1 << 24;
    private static final int HASH_BYTES = 32;
    private static final byte[] EMPTY = merkleLeaf(new byte[0]);

    public record Root(String format, String mapId, long metadataRevision, long artifactRevision, String initialPageId,
            CartographyArchiveRef archive, String treeRoot) {
        public Root {
            if (!FORMAT.equals(format) || metadataRevision <= 0 || artifactRevision <= 0 || artifactRevision > metadataRevision
                    || initialPageId == null || !initialPageId.matches("[a-z0-9_-]{1,64}")) {
                throw new IllegalArgumentException("Invalid cartography preview root");
            }
            PackagePaths.requireId(mapId);
            PackagePaths.requireHash(treeRoot);
            if (archive == null || archive.bytes() > (long) MAX_LEAVES * BLOCK_BYTES)
                throw new IllegalArgumentException("Cartography preview exceeds its index range");
        }

        int blocks() { return Math.toIntExact((archive.bytes() - 1) / BLOCK_BYTES + 1); }

        private int leaves() {
            return blocks() == 1 ? 1 : Integer.highestOneBit(blocks() - 1) << 1;
        }

        int blockBytes(int block) throws IOException {
            if (block < 0 || block >= blocks()) throw new IOException("Cartography preview block is outside the archive");
            return (int) Math.min(BLOCK_BYTES, archive.bytes() - (long) block * BLOCK_BYTES);
        }

        private int depth() { return Integer.numberOfTrailingZeros(leaves()); }
    }

    private CartographyPreviewPages() {}

    public static byte[] encode(Root root) {
        return StrictJson.GSON.toJson(root).getBytes(java.nio.charset.StandardCharsets.UTF_8);
    }

    public static Root decode(byte[] bytes) throws IOException {
        if (bytes.length > ROOT_BYTES) throw new IOException("Cartography preview root exceeds its byte limit");
        return StrictJson.decode(StrictJson.parse(bytes), Root.class);
    }

    public static Root read(Path path) throws IOException {
        try (var input = Files.newInputStream(path, LinkOption.NOFOLLOW_LINKS)) {
            return decode(input.readNBytes(ROOT_BYTES + 1));
        }
    }

    public static Root build(Path archive, Path tree, CartographyArchiveRef reference, PackageManifestIdentity identity,
            PackageScratch scratch, PackageHashes.Checkpoint checkpoint) throws IOException {
        var provisional = new Root(FORMAT, identity.mapId(), identity.metadataRevision(), identity.artifactRevision(),
            identity.initialPageId(), reference, "0".repeat(64));
        var empty = new byte[BLOCK_BYTES];
        long remaining = treeBytes(provisional);
        try (var output = scratch.open(tree, remaining)) {
            while (remaining != 0) {
                checkpoint.check();
                int count = (int) Math.min(remaining, empty.length);
                output.write(empty, 0, count);
                remaining -= count;
            }
        }
        try (var nodes = new RandomAccessFile(tree.toFile(), "rw")) {
            visitLeaves(archive, provisional, checkpoint, (index, hash) -> write(nodes, index, hash));
            for (int node = provisional.leaves() - 1; node >= 1; node--) {
                checkpoint.check();
                write(nodes, node, merkleBranch(read(nodes, node * 2), read(nodes, node * 2 + 1)));
            }
            return new Root(provisional.format(), provisional.mapId(), provisional.metadataRevision(), provisional.artifactRevision(),
                provisional.initialPageId(), reference, HexFormat.of().formatHex(read(nodes, 1)));
        }
    }

    public record PackageManifestIdentity(String mapId, long metadataRevision, long artifactRevision, String initialPageId) {}

    public static void validate(Path archive, Path tree, Root root, PackageHashes.Checkpoint checkpoint) throws IOException {
        try (var nodes = openTree(tree, root)) {
            visitLeaves(archive, root, checkpoint, (index, hash) -> requireEqual(hash, read(nodes, index)));
            for (int node = root.leaves() - 1; node >= 1; node--) {
                checkpoint.check();
                requireEqual(merkleBranch(read(nodes, node * 2), read(nodes, node * 2 + 1)), read(nodes, node));
            }
            requireEqual(read(nodes, 1), HexFormat.of().parseHex(root.treeRoot()));
        }
    }

    public static int responseBytes(Root root, int block) throws IOException {
        return root.blockBytes(block) + root.depth() * HASH_BYTES;
    }

    public static byte[] response(Path archive, Path tree, Root root, int block) throws IOException {
        int content = root.blockBytes(block);
        byte[] response = new byte[responseBytes(root, block)];
        try (var input = new RandomAccessFile(archive.toFile(), "r"); var nodes = openTree(tree, root)) {
            if (input.length() != root.archive().bytes()) throw new IOException("Cartography preview archive length differs");
            input.seek((long) block * BLOCK_BYTES);
            input.readFully(response, 0, content);
            for (int node = root.leaves() + block, offset = content; node > 1; node /= 2, offset += HASH_BYTES) {
                nodes.seek(offset(node ^ 1));
                nodes.readFully(response, offset, HASH_BYTES);
            }
        }
        verify(root, block, response);
        return response;
    }

    public static byte[] verify(Root root, int block, byte[] response) throws IOException {
        int content = root.blockBytes(block);
        if (response.length != responseBytes(root, block)) throw new IOException("Cartography preview proof length differs");
        byte[] bytes = Arrays.copyOf(response, content);
        byte[] hash = merkleLeaf(bytes);
        for (int node = root.leaves() + block, offset = content; node > 1; node /= 2, offset += HASH_BYTES) {
            var sibling = Arrays.copyOfRange(response, offset, offset + HASH_BYTES);
            hash = (node & 1) == 0 ? merkleBranch(hash, sibling) : merkleBranch(sibling, hash);
        }
        requireEqual(hash, HexFormat.of().parseHex(root.treeRoot()));
        return bytes;
    }

    private static RandomAccessFile openTree(Path tree, Root root) throws IOException {
        if (!Files.isRegularFile(tree, LinkOption.NOFOLLOW_LINKS) || Files.size(tree) != treeBytes(root))
            throw new IOException("Cartography preview index length differs");
        return new RandomAccessFile(tree.toFile(), "r");
    }

    private static void visitLeaves(Path archive, Root root, PackageHashes.Checkpoint checkpoint, NodeWriter row) throws IOException {
        var digest = PackageHashes.sha256Digest();
        try (InputStream input = new BufferedInputStream(Files.newInputStream(archive, LinkOption.NOFOLLOW_LINKS))) {
            for (int block = 0; block < root.leaves(); block++) {
                checkpoint.check();
                byte[] hash = EMPTY;
                if (block < root.blocks()) {
                    int size = root.blockBytes(block);
                    byte[] bytes = input.readNBytes(size);
                    if (bytes.length != size) throw new IOException("Cartography preview archive is truncated");
                    digest.update(bytes);
                    hash = merkleLeaf(bytes);
                }
                row.write(root.leaves() + block, hash);
            }
            if (input.read() != -1 || !HexFormat.of().formatHex(digest.digest()).equals(root.archive().sha256()))
                throw new IOException("Cartography preview archive differs from the map");
        }
    }

    private static long treeBytes(Root root) { return (2L * root.leaves() - 1) * HASH_BYTES; }

    private static long offset(int node) { return (long) (node - 1) * HASH_BYTES; }

    private static byte[] read(RandomAccessFile tree, int node) throws IOException {
        byte[] bytes = new byte[HASH_BYTES];
        tree.seek(offset(node));
        tree.readFully(bytes);
        return bytes;
    }

    private static void write(RandomAccessFile tree, int node, byte[] hash) throws IOException {
        tree.seek(offset(node));
        tree.write(hash);
    }

    private static void requireEqual(byte[] actual, byte[] expected) throws IOException {
        if (!Arrays.equals(actual, expected)) throw new IOException("Cartography preview page proof differs from its root");
    }

    @FunctionalInterface
    private interface NodeWriter {
        void write(int index, byte[] hash) throws IOException;
    }
}
