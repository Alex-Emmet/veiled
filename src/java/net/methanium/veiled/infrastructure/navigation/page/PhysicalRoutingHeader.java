package net.methanium.veiled.infrastructure.navigation.page;

import java.io.IOException;
import java.nio.ByteBuffer;
import net.methanium.veiled.infrastructure.navigation.storage.InvalidNavigationArtifactException;

final class PhysicalRoutingHeader {
    private PhysicalRoutingHeader() {}

    static PhysicalRoutingHierarchy hierarchy(byte[] header) throws IOException {
        int format = PagedNavigationFile.version(header);
        if (!PagedNavigationFile.routingHierarchyFormat(format)) return PhysicalRoutingHierarchy.empty();
        roads(header);
        return PhysicalRoutingHierarchy.decode(ByteBuffer.wrap(header,
            ShardedNavigationFile.HEADER_BYTES + PagedNavigationFile.SHARDED_CONTEXT_BYTES, PhysicalRoutingHierarchy.BYTES).slice(),
            format == PagedNavigationFile.CROSSING_HIERARCHY_FORMAT);
    }

    static void verify(PagedNavigationFile artifact, Runnable checkpoint) throws IOException {
        int format = artifact.identity().formatVersion();
        if (!PagedNavigationFile.routingHierarchyFormat(format)) return;
        byte[] expected = hierarchy(artifact.header()).encode();
        byte[] actual = artifact.sharded().routingHierarchy(format, checkpoint).encode();
        if (!java.util.Arrays.equals(expected, actual))
            throw new InvalidNavigationArtifactException("Physical routing hierarchy differs from navigation pages");
    }

    static int contextBytes(int format) {
        return PagedNavigationFile.SHARDED_CONTEXT_BYTES
            + (PagedNavigationFile.routingHierarchyFormat(format) ? PhysicalRoutingHierarchy.BYTES : 0);
    }

    static long pathStart(byte[] header, int format) throws IOException {
        if (!PagedNavigationFile.shardedPaths(format)) return ByteBuffer.wrap(header).getLong(Integer.BYTES * 2 + Long.BYTES);
        long physicalLength = ByteBuffer.wrap(header).getLong(Integer.BYTES * 2);
        if (physicalLength < ShardedNavigationFile.HEADER_BYTES || physicalLength > Long.MAX_VALUE - contextBytes(format))
            throw new InvalidNavigationArtifactException("Invalid sharded physical extent");
        return physicalLength + contextBytes(format);
    }

    static RoadAssetDirectory.Root roads(byte[] header) throws IOException {
        int format = PagedNavigationFile.version(header);
        int expected = PagedNavigationFile.routingHierarchyFormat(format)
            ? PagedNavigationFile.ROUTING_HEADER_BYTES : PagedNavigationFile.SHARDED_HEADER_BYTES;
        if (!PagedNavigationFile.shardedPaths(format) || header.length != expected)
            throw new InvalidNavigationArtifactException("Invalid sharded navigation root length or format");
        long start = pathStart(header, format);
        ShardedNavigationFile.decodeRoot(null, header, start - contextBytes(format));
        if (ByteBuffer.wrap(header).getLong(ShardedNavigationFile.HEADER_BYTES) < 0)
            throw new InvalidNavigationArtifactException("Invalid sharded navigation revision");
        int fixed = ShardedNavigationFile.HEADER_BYTES + contextBytes(format);
        var extension = ByteBuffer.wrap(header, fixed, RoadAssetDirectory.ROOT_BYTES);
        return RoadAssetDirectory.root(extension, start, extension.getLong(fixed));
    }
}
