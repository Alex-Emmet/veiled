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
import net.methanium.veiled.infrastructure.navigation.graph.NavigationGraphValidator;
import net.methanium.veiled.map.model.position.PositionRegion;

final class PagedNavigationReachability {
    private static final int MAX_RETAINED_PAGES = 8;
    private static final int REF_BYTES = Long.BYTES + Integer.BYTES;

    private record LocatedPage(NavigationPageDirectory.Descriptor descriptor, NavigationPage page) {}

    private final PagedNavigationFile artifact;
    private final Runnable checkpoint;
    private final LinkedHashMap<NavigationPageId, LocatedPage> cache = new LinkedHashMap<>(8, .75f, true);
    private final ByteBuffer byteBuffer = ByteBuffer.allocate(1);
    private final ByteBuffer refBuffer = ByteBuffer.allocate(REF_BYTES);

    PagedNavigationReachability(PagedNavigationFile artifact, Runnable checkpoint) {
        this.artifact = artifact;
        this.checkpoint = checkpoint;
    }

    void validate(Path scratchDirectory, NavigationNodeRef origin, List<PositionRegion> required) throws IOException {
        var scratch = new ArrayList<Path>(3);
        try {
            var queuePath = temporary(scratchDirectory, scratch);
            var forwardPath = temporary(scratchDirectory, scratch);
            var backwardPath = temporary(scratchDirectory, scratch);
            try (var queue = open(queuePath); var forward = open(forwardPath); var backward = open(backwardPath)) {
                traverse(origin, queue, forward, null, null);
                queue.truncate(0);
                var remaining = new ArrayList<>(required);
                traverse(origin, queue, backward, forward, remaining);
                if (!remaining.isEmpty()) throw NavigationGraphValidator.destinationFailure("destination_unreachable", remaining.getFirst());
            }
        } finally {
            for (var path : scratch) Files.deleteIfExists(path);
        }
    }

    private void traverse(NavigationNodeRef origin, FileChannel queue, FileChannel visited,
            FileChannel forward, List<PositionRegion> remaining) throws IOException {
        queue.position(0);
        enqueue(origin, queue, visited);
        for (long cursor = 0; cursor < queue.position(); cursor = Math.addExact(cursor, REF_BYTES)) {
            checkpoint.run();
            var ref = next(queue, cursor);
            var located = locate(ref.page());
            var node = located.page().nodes().get(ref.localId());
            if (forward == null) {
                for (var arc : node.outgoing()) enqueue(arc.target(), queue, visited);
            } else {
                long offset = byteOffset(located, ref);
                if ((readByte(forward, offset) & bit(ref)) != 0) {
                    var p = node.geometry().position();
                    remaining.removeIf(target -> target.target().contains(p.x, p.y, p.z));
                    if (remaining.isEmpty()) return;
                }
                for (var predecessor : node.incoming()) enqueue(predecessor, queue, visited);
            }
        }
    }

    private NavigationNodeRef next(FileChannel queue, long cursor) throws IOException {
        refBuffer.clear();
        while (refBuffer.hasRemaining()) {
            if (queue.read(refBuffer, cursor + refBuffer.position()) < 0) throw new IOException("Truncated navigation validation queue");
        }
        refBuffer.flip();
        return new NavigationNodeRef(new NavigationPageId(refBuffer.getLong()), refBuffer.getInt());
    }

    private void enqueue(NavigationNodeRef ref, FileChannel queue, FileChannel visited) throws IOException {
        var located = locate(ref.page());
        long offset = byteOffset(located, ref);
        int previous = readByte(visited, offset), bit = bit(ref);
        if ((previous & bit) != 0) return;

        byteBuffer.clear();
        byteBuffer.put((byte) (previous | bit)).flip();
        while (byteBuffer.hasRemaining()) visited.write(byteBuffer, offset);

        refBuffer.clear();
        refBuffer.putLong(ref.page().value()).putInt(ref.localId()).flip();
        PagedNavigationFile.writeFully(queue, refBuffer);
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

    private static long byteOffset(LocatedPage located, NavigationNodeRef ref) {
        // Each encoded page has more bytes than its node bitset, so these ranges cannot overlap.
        return located.descriptor().offset() + ref.localId() / Byte.SIZE;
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
