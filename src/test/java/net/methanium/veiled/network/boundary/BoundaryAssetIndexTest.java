package net.methanium.veiled.network.boundary;

import static org.junit.jupiter.api.Assertions.*;

import java.util.HashMap;
import java.util.List;
import java.util.Map;
import net.methanium.veiled.hosting.catalogue.archive.PackageHashes;
import net.methanium.veiled.position.boundary.BoundaryGeometryContract;
import net.methanium.veiled.spatial.SpatialContextId;
import org.junit.jupiter.api.Test;

final class BoundaryAssetIndexTest {
    private final SpatialContextId context = SpatialContextId.create();
    private final Map<String, byte[]> available = new HashMap<>();
    private final byte[] first = new byte[BoundaryAssetIndex.PAGE_BYTES];
    private final byte[] second = new byte[BoundaryAssetIndex.PAGE_BYTES];

    private BoundaryAssetRoot root() {
        second[0] = 1;
        String a = PackageHashes.sha256(first);
        String b = PackageHashes.sha256(second);
        available.put(a, first);
        available.put(b, second);
        byte[] directory = new BoundaryAssetIndex.Directory(true, List.of(
            new BoundaryAssetIndex.Entry(0, 1, first.length, a),
            new BoundaryAssetIndex.Entry(1, 1, second.length, b))).encode();
        String digest = PackageHashes.sha256(directory);
        available.put(digest, directory);
        return new BoundaryAssetRoot(context, 4, 2, BoundaryAssetRoot.FORMAT,
            BoundaryGeometryContract.V2.compilerVersion(), a, digest, 2);
    }

    private BoundaryAssetIndex index(BoundaryAssetRoot root, long allowance) {
        return new BoundaryAssetIndex(root, (owner, digest, limit) -> available.get(digest), allowance);
    }

    @Test void evictionAndReloadGiveIdenticalPagesWithDifferentAllowances() throws Exception {
        var root = root();
        var small = index(root, BoundaryAssetIndex.PAGE_BYTES);
        var large = index(root, 4L * BoundaryAssetIndex.PAGE_BYTES);
        for (long ordinal : new long[] {1, 0, 1, 0}) {
            assertArrayEquals(large.page(context, 4, 2, ordinal), small.page(context, 4, 2, ordinal));
            assertTrue(small.residentBytes() <= BoundaryAssetIndex.PAGE_BYTES);
        }
        small.evict();
        assertEquals(0, small.residentBytes());
        assertArrayEquals(first, small.page(context, 4, 2, 0));
    }

    @Test void missingAndOutOfOrderPagesRemainPending() throws Exception {
        var root = root();
        var index = index(root, BoundaryAssetIndex.PAGE_BYTES);
        String hash = PackageHashes.sha256(first);
        available.remove(hash);
        assertNull(index.page(context, 4, 2, 0));
        assertArrayEquals(second, index.page(context, 4, 2, 1));
        available.put(hash, first);
        assertArrayEquals(first, index.page(context, 4, 2, 0));
    }

    @Test void rejectsStaleOwnershipAndUnauthenticatedPages() {
        var root = root();
        var index = index(root, BoundaryAssetIndex.PAGE_BYTES);
        assertThrows(IllegalArgumentException.class, () -> index.page(context, 3, 2, 0));
        assertThrows(IllegalArgumentException.class, () -> index.page(context, 4, 1, 0));
        assertThrows(IllegalArgumentException.class, () -> index.page(SpatialContextId.create(), 4, 2, 0));
        assertThrows(IllegalArgumentException.class, () -> index.page(context, 4, 2, Long.MAX_VALUE));
        available.put(PackageHashes.sha256(first), second);
        assertThrows(IllegalArgumentException.class, () -> index.page(context, 4, 2, 0));
    }

    @Test void streamsAcrossDirectoryEdgesWithoutCollectingPageHashesInTheRoot() throws Exception {
        for (int count : new int[] {1, 128, 130, 16_384}) {
            available.clear();
            var writer = new BoundaryAssetWriter(available::put);
            for (int ordinal = 0; ordinal < count; ordinal++)
                writer.append(java.nio.ByteBuffer.allocate(4).putInt(ordinal).array());
            var root = writer.finish(context, 4, 2);
            assertEquals(count, root.pageCount());
            var index = index(root, BoundaryAssetIndex.PAGE_BYTES);
            for (long ordinal : new long[] {0, count / 2, count - 1})
                assertEquals(ordinal, java.nio.ByteBuffer.wrap(index.page(context, 4, 2, ordinal)).getInt());
        }
    }

    @Test void validatesRangesAndSizesBeforeReadingChildren() {
        String digest = PackageHashes.sha256(first);
        assertThrows(IllegalArgumentException.class, () -> new BoundaryAssetIndex.Entry(Long.MAX_VALUE, 1, 1, digest));
        assertThrows(IllegalArgumentException.class, () -> new BoundaryAssetIndex.Entry(0, 1, Integer.MAX_VALUE, digest));
        assertThrows(IllegalArgumentException.class, () -> new BoundaryAssetIndex.Directory(true, List.of(
            new BoundaryAssetIndex.Entry(0, 1, 1, digest), new BoundaryAssetIndex.Entry(2, 1, 1, digest))));
        assertThrows(IllegalArgumentException.class, () -> BoundaryAssetIndex.Directory.decode(new byte[BoundaryAssetIndex.DIRECTORY_BYTES + 1]));
    }
}
