package net.methanium.veiled.infrastructure.navigation.page;

import java.io.IOException;
import java.nio.ByteBuffer;
import java.nio.channels.FileChannel;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardOpenOption;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import net.methanium.veiled.spatial.navigation.page.NavigationPage;
import net.methanium.veiled.spatial.navigation.page.ShardedNavigationPage;
import net.methanium.veiled.spatial.navigation.page.NavigationNodeRef;
import net.methanium.veiled.spatial.navigation.page.NavigationPageId;
import net.methanium.veiled.hosting.catalogue.archive.PackageScratch;
import net.methanium.veiled.infrastructure.navigation.graph.NavigationGraphValidator;
import net.methanium.veiled.map.model.position.PositionRegion;

final class PagedNavigationReachability {
    private static final int MAX_RETAINED_PAGES = 8;
    private static final int REF_BYTES = 2 * Long.BYTES + Integer.BYTES;

    private record LocatedPage(NavigationPageDirectory.Descriptor descriptor, NavigationPage page) {}
    private record Workspace(PackageScratch scratch, long sparseBlockBytes) {}

    private final PagedNavigationFile artifact;
    private final ShardedNavigationFile sharded;
    private final Runnable checkpoint;
    private final LinkedHashMap<NavigationPageId, LocatedPage> cache = new LinkedHashMap<>(8, .75f, true);
    private final ByteBuffer byteBuffer = ByteBuffer.allocate(1);
    private final ByteBuffer refBuffer = ByteBuffer.allocate(REF_BYTES);

    PagedNavigationReachability(PagedNavigationFile artifact, Runnable checkpoint) {
        this.artifact = artifact;
        sharded = artifact.sharded();
        this.checkpoint = checkpoint;
    }

    void validate(Path scratchDirectory, NavigationNodeRef origin, List<PositionRegion> required) throws IOException {
        validate(scratchDirectory, origin, required, null);
    }

    @FunctionalInterface
    interface Regions {
        void visit(RegionVisitor visitor) throws IOException;
    }

    @FunctionalInterface
    interface RegionVisitor {
        void accept(PositionRegion target) throws IOException;
    }

    void validate(Path scratchDirectory, NavigationNodeRef origin, Regions regions) throws IOException {
        validate(scratchDirectory, origin, null, regions);
    }

    private void validate(Path scratchDirectory, NavigationNodeRef origin, List<PositionRegion> required, Regions regions)
            throws IOException {
        var scratch = new ArrayList<Path>(3);
        try (var reservation = PackageScratch.track(scratchDirectory)) {
            var workspace = new Workspace(reservation, reservation.blockSize());
            var queuePath = temporary(scratchDirectory, scratch);
            var forwardPath = temporary(scratchDirectory, scratch);
            var backwardPath = temporary(scratchDirectory, scratch);
            try (var queue = open(queuePath); var forward = open(forwardPath); var backward = open(backwardPath)) {
                traverse(origin, queue, forward, null, null, workspace);
                queue.truncate(0);
                if (regions == null) {
                    var remaining = new ArrayList<>(required);
                    traverse(origin, queue, backward, forward, remaining, workspace);
                    if (!remaining.isEmpty()) {
                        throw NavigationGraphValidator.destinationFailure("destination_unreachable", remaining.getFirst());
                    }
                } else {
                    traverse(origin, queue, backward, forward, null, workspace);
                    regions.visit(target -> {
                        if (!reachable(target, forward, backward)) {
                            throw NavigationGraphValidator.destinationFailure("destination_unreachable", target);
                        }
                    });
                }
            }
        } finally {
            for (var path : scratch) Files.deleteIfExists(path);
        }
    }

    private void traverse(NavigationNodeRef origin, FileChannel queue, FileChannel visited,
            FileChannel forward, List<PositionRegion> remaining, Workspace workspace) throws IOException {
        queue.position(0);
        enqueue(origin, queue, visited, workspace);
        for (long cursor = 0; cursor < queue.position(); cursor = Math.addExact(cursor, REF_BYTES)) {
            checkpoint.run();
            var ref = next(queue, cursor);
            if (sharded != null) {
                if (traverseSharded(ref, queue, visited, forward, remaining, workspace)) return;
                continue;
            }
            var node = locate(ref.page()).page().nodes().get(ref.localId());
            if (forward == null) {
                for (var arc : node.outgoing()) enqueue(arc.target(), queue, visited, workspace);
            } else {
                long offset = byteOffset(ref);
                if ((readByte(forward, offset) & bit(ref)) != 0) {
                    var p = node.geometry().position();
                    remaining.removeIf(target -> target.target().contains(p.x, p.y, p.z));
                    if (remaining.isEmpty()) return;
                }
                for (var predecessor : node.incoming()) enqueue(predecessor, queue, visited, workspace);
            }
        }
    }

    private boolean traverseSharded(NavigationNodeRef ref, FileChannel queue, FileChannel visited,
            FileChannel forward, List<PositionRegion> remaining, Workspace workspace) throws IOException {
        var node = sharded.node(ref, checkpoint);
        if (remaining != null && (readByte(forward, byteOffset(ref)) & bit(ref)) != 0) {
            var p = node.geometry().position();
            remaining.removeIf(target -> target.target().contains(p.x, p.y, p.z));
            if (remaining.isEmpty()) return true;
        }
        var kind = forward == null ? ShardedNavigationPage.Kind.OUTGOING : ShardedNavigationPage.Kind.INCOMING;
        long degree = forward == null ? node.outgoing() : node.incoming();
        for (long ordinal = 0; ordinal < degree;) {
            var key = ShardedNavigationPage.Key.adjacency(ref, kind, ordinal);
            var page = sharded.read(key, checkpoint);
            if (page == null || page.size() != ShardedNavigationFile.continuationSize(degree, ordinal))
                throw ShardedNavigationFile.invalid("Missing physical adjacency during destination validation");
            switch (page) {
                case ShardedNavigationPage.Outgoing arcs -> {
                    for (var arc : arcs.entries()) enqueue(arc.target(), queue, visited, workspace);
                }
                case ShardedNavigationPage.Incoming refs -> {
                    for (var predecessor : refs.entries()) enqueue(predecessor, queue, visited, workspace);
                }
                default -> throw ShardedNavigationFile.invalid("Unexpected page during physical destination validation");
            }
            ordinal += page.size();
        }
        return false;
    }

    private boolean reachable(PositionRegion target, FileChannel forward, FileChannel backward) throws IOException {
        var cursor = new NavigationGoalCursor(target);
        while (cursor.page() != null) {
            checkpoint.run();
            var coordinate = sharded.coordinateAtOrAfter(cursor.page(), checkpoint);
            if (!cursor.page().equals(coordinate)) {
                cursor.skipTo(coordinate);
                continue;
            }
            for (long shard = 0;; shard++) {
                var key = ShardedNavigationPage.Key.nodes(coordinate, shard);
                if (!(sharded.read(key, checkpoint) instanceof ShardedNavigationPage.Nodes nodes)) break;
                long offset = sharded.nodeShardStorageOffset(coordinate, shard, checkpoint);
                for (var node : nodes.entries()) {
                    var point = node.geometry().position();
                    if (!target.target().contains(point.x, point.y, point.z)) continue;

                    int id = node.geometry().id();
                    int bit = 1 << (id % Byte.SIZE);
                    long location = offset + id / Byte.SIZE;
                    if ((readByte(forward, location) & readByte(backward, location) & bit) != 0) return true;
                }
            }
            cursor.advance();
        }
        return false;
    }

    private NavigationNodeRef next(FileChannel queue, long cursor) throws IOException {
        refBuffer.clear();
        while (refBuffer.hasRemaining()) {
            if (queue.read(refBuffer, cursor + refBuffer.position()) < 0) throw new IOException("Truncated navigation validation queue");
        }
        refBuffer.flip();
        return new NavigationNodeRef(new NavigationPageId(refBuffer.getLong()), refBuffer.getLong(), refBuffer.getInt());
    }

    private void enqueue(NavigationNodeRef ref, FileChannel queue, FileChannel visited, Workspace workspace) throws IOException {
        long offset = byteOffset(ref);
        int previous = readByte(visited, offset), bit = bit(ref);
        if ((previous & bit) != 0) return;

        byteBuffer.clear();
        byteBuffer.put((byte) (previous | bit)).flip();
        workspace.scratch().writeSparse(visited, byteBuffer, offset, workspace.sparseBlockBytes());

        workspace.scratch().requireRemaining(REF_BYTES);
        refBuffer.clear();
        refBuffer.putLong(ref.page().value()).putLong(ref.shard()).putInt(ref.localId()).flip();
        PagedNavigationFile.writeFully(queue, refBuffer);
        workspace.scratch().wrote(REF_BYTES);
    }

    private LocatedPage locate(NavigationPageId id) throws IOException {
        var found = cache.get(id);
        if (found == null) {
            var descriptor = artifact.descriptor(id, checkpoint);
            if (descriptor == null) throw new IOException("Validated navigation page disappeared");
            found = new LocatedPage(descriptor, artifact.decode(descriptor, checkpoint));
            cache.put(id, found);
            if (cache.size() > MAX_RETAINED_PAGES) cache.pollFirstEntry();
        }
        return found;
    }

    private long byteOffset(NavigationNodeRef ref) throws IOException {
        // Each encoded page has more bytes than its node bitset, so these ranges cannot overlap.
        long offset = sharded == null ? locate(ref.page()).descriptor().offset()
            : sharded.nodeShardStorageOffset(ref.page(), ref.shard(), checkpoint);
        return offset + ref.localId() / Byte.SIZE;
    }

    private static int bit(NavigationNodeRef ref) { return 1 << (ref.localId() % Byte.SIZE); }

    private int readByte(FileChannel file, long offset) throws IOException {
        byteBuffer.clear();
        return file.read(byteBuffer, offset) == 1 ? Byte.toUnsignedInt(byteBuffer.get(0)) : 0;
    }

    private static FileChannel open(Path path) throws IOException {
        return FileChannel.open(path, StandardOpenOption.READ, StandardOpenOption.WRITE);
    }

    private static Path temporary(Path directory, List<Path> owned) throws IOException {
        var path = Files.createTempFile(directory, "navigation-reachability-", ".tmp");
        owned.add(path);
        return path;
    }
}
