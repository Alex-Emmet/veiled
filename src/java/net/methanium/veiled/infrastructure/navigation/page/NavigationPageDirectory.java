package net.methanium.veiled.infrastructure.navigation.page;

import java.io.DataInputStream;
import java.io.IOException;
import java.nio.ByteBuffer;
import java.nio.channels.FileChannel;
import java.util.HexFormat;
import net.methanium.veiled.infrastructure.navigation.storage.InvalidNavigationArtifactException;
import net.methanium.veiled.infrastructure.navigation.storage.NavigationBytes;

final class NavigationPageDirectory {
    private static final int HASH_BYTES = 32;
    private static final int REFERENCE_BYTES = Long.BYTES + Integer.BYTES + HASH_BYTES;
    static final int DESCRIPTOR_BYTES = Long.BYTES * 2 + Integer.BYTES * 3 + HASH_BYTES;
    static final int LEAF_BYTES = 1 + DESCRIPTOR_BYTES;
    static final int BRANCH_BYTES = 1 + Long.BYTES + REFERENCE_BYTES * 2;

    record Descriptor(NavigationPageId id, long offset, int encodedBytes, int nodes, int edges, String hash) {
        Descriptor {
            if (offset < PagedNavigationFile.HEADER_BYTES || encodedBytes < 12 || encodedBytes > NavigationPageCodec.MAX_BYTES
                    || nodes <= 0 || nodes > NavigationPage.MAX_NODES || edges < 0 || edges > NavigationPage.MAX_EDGES)
                throw new IllegalArgumentException("Invalid navigation page descriptor");
        }
    }

    record Reference(long offset, int length, String hash) {
        Reference {
            if (offset < PagedNavigationFile.HEADER_BYTES || length != LEAF_BYTES && length != BRANCH_BYTES)
                throw new IllegalArgumentException("Invalid navigation directory reference");
        }
    }

    sealed interface Entry permits Leaf, Branch {}
    record Leaf(Descriptor descriptor) implements Entry {}
    record Branch(NavigationPageId split, Reference lower, Reference upper) implements Entry {}
    private record Subtree(Reference reference, NavigationPageId maximum) {}
    private NavigationPageDirectory() {}

    static Reference build(FileChannel file, DataInputStream descriptors, long pages, Runnable checkpoint) throws IOException {
        return pages == 0 ? null : writeTree(file, descriptors, pages, checkpoint).reference();
    }

    private static Subtree writeTree(FileChannel file, DataInputStream descriptors, long pages, Runnable checkpoint) throws IOException {
        checkpoint.run();
        if (pages == 1) {
            byte[] bytes = new byte[LEAF_BYTES];
            bytes[0] = 1;
            descriptors.readFully(bytes, 1, DESCRIPTOR_BYTES);
            var id = new NavigationPageId(ByteBuffer.wrap(bytes).getLong(1));
            return new Subtree(append(file, bytes), id);
        }

        long half = pages / 2;
        var lower = writeTree(file, descriptors, half, checkpoint);
        var upper = writeTree(file, descriptors, pages - half, checkpoint);
        var branch = ByteBuffer.allocate(BRANCH_BYTES).put((byte) 2).putLong(lower.maximum().value());
        writeReference(branch, lower.reference());
        writeReference(branch, upper.reference());
        return new Subtree(append(file, branch.array()), upper.maximum());
    }

    private static Reference append(FileChannel file, byte[] bytes) throws IOException {
        var reference = new Reference(file.position(), bytes.length, NavigationBytes.contentHash(bytes, () -> {}));
        PagedNavigationFile.writeFully(file, ByteBuffer.wrap(bytes));
        return reference;
    }

    static void writeDescriptor(ByteBuffer output, Descriptor descriptor) {
        output.putLong(descriptor.id().value()).putLong(descriptor.offset()).putInt(descriptor.encodedBytes())
            .putInt(descriptor.nodes()).putInt(descriptor.edges()).put(HexFormat.of().parseHex(descriptor.hash()));
    }

    private static Descriptor readDescriptor(ByteBuffer input) {
        return new Descriptor(new NavigationPageId(input.getLong()), input.getLong(), input.getInt(),
            input.getInt(), input.getInt(), readHash(input));
    }

    static void writeReference(ByteBuffer output, Reference reference) {
        output.putLong(reference.offset()).putInt(reference.length()).put(HexFormat.of().parseHex(reference.hash()));
    }

    static Reference readReference(ByteBuffer input) {
        return new Reference(input.getLong(), input.getInt(), readHash(input));
    }

    private static String readHash(ByteBuffer input) {
        byte[] bytes = new byte[HASH_BYTES];
        input.get(bytes);
        return HexFormat.of().formatHex(bytes);
    }

    static Entry decode(byte[] bytes, Reference reference, Runnable checkpoint) throws IOException {
        if (bytes.length != reference.length() || !NavigationBytes.contentHash(bytes, checkpoint).equals(reference.hash()))
            throw new InvalidNavigationArtifactException("Navigation directory content differs from its parent");

        var input = ByteBuffer.wrap(bytes);
        int tag = input.get();
        try {
            if (tag == 1 && bytes.length == LEAF_BYTES) return new Leaf(readDescriptor(input));
            if (tag == 2 && bytes.length == BRANCH_BYTES)
                return new Branch(new NavigationPageId(input.getLong()), readReference(input), readReference(input));
            throw new InvalidNavigationArtifactException("Invalid navigation directory node");
        } catch (IllegalArgumentException failure) {
            throw new InvalidNavigationArtifactException("Invalid navigation directory data", failure);
        }
    }
}
