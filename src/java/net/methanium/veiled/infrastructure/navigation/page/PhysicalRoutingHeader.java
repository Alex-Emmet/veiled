package net.methanium.veiled.infrastructure.navigation.page;

import net.methanium.veiled.spatial.navigation.format.NavigationArtifactHeader;
import java.io.IOException;
import java.nio.ByteBuffer;
import net.methanium.veiled.spatial.navigation.format.InvalidNavigationArtifactException;

final class PhysicalRoutingHeader {
    private PhysicalRoutingHeader() {}

    static PhysicalRoutingHierarchy hierarchy(byte[] header) throws IOException {
        int format = PagedNavigationFile.version(header);
        if (!PagedNavigationFile.routingHierarchyFormat(format)) return PhysicalRoutingHierarchy.empty();
        roads(header);
        return PhysicalRoutingHierarchy.decode(ByteBuffer.wrap(header,
            ShardedNavigationFile.HEADER_BYTES + PagedNavigationFile.SHARDED_CONTEXT_BYTES, PhysicalRoutingHierarchy.BYTES).slice(),
            format >= PagedNavigationFile.CROSSING_HIERARCHY_FORMAT);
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
        return NavigationArtifactHeader.contextBytes(format);
    }

    static long pathStart(byte[] header, int format) throws IOException {
        return NavigationArtifactHeader.pathStart(header, format);
    }

    static RoadAssetDirectory.Root roads(byte[] header) throws IOException {
        return RoadAssetDirectory.root(NavigationArtifactHeader.decodeShardedRoadRoot(header));
    }
}
