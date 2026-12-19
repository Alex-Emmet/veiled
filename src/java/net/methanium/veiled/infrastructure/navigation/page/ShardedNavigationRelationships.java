package net.methanium.veiled.infrastructure.navigation.page;

import java.io.IOException;
import java.nio.ByteBuffer;
import java.nio.channels.FileChannel;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardOpenOption;
import java.util.Collections;
import java.util.LinkedHashMap;
import net.methanium.veiled.spatial.navigation.page.ShardedNavigationPage;
import net.methanium.veiled.spatial.navigation.page.NavigationNodeRef;
import net.methanium.veiled.hosting.catalogue.archive.PackageScratch;
import net.methanium.veiled.spatial.navigation.format.InvalidNavigationArtifactException;
import net.methanium.veiled.map.model.position.PositionRegion;

final class ShardedNavigationRelationships {
    private record Incoming(ShardedNavigationPage.Incoming page, long offset) {}

    private final ShardedNavigationFile physical;
    private final FileChannel matched;
    private final Runnable checkpoint;
    private final PackageScratch reservation;
    private final long blockBytes;
    private final ByteBuffer marker = ByteBuffer.allocate(1);
    private final LinkedHashMap<ShardedNavigationPage.Key, ShardedNavigationPage.Nodes> nodes = new LinkedHashMap<>(16, .75f, true);
    private final LinkedHashMap<ShardedNavigationPage.Key, Incoming> incoming = new LinkedHashMap<>(16, .75f, true);

    private ShardedNavigationRelationships(ShardedNavigationFile physical, FileChannel matched, PackageScratch reservation,
            Runnable checkpoint) throws IOException {
        this.physical = physical;
        this.matched = matched;
        this.checkpoint = checkpoint;
        this.reservation = reservation;
        this.blockBytes = reservation.blockSize();
    }

    static NavigationNodeRef validate(ShardedNavigationFile physical, PositionRegion origin, Path scratch, boolean seedIndex,
            Runnable checkpoint)
            throws IOException {
        var path = Files.createTempFile(scratch, "navigation-relationships-", ".tmp");
        try (var reservation = PackageScratch.track(scratch);
                var matched = FileChannel.open(path, StandardOpenOption.WRITE, StandardOpenOption.READ, StandardOpenOption.SPARSE)) {
            return physical.validate(origin, new ShardedNavigationRelationships(physical, matched, reservation, checkpoint),
                seedIndex, checkpoint);
        } finally {
            Files.deleteIfExists(path);
        }
    }

    void accept(ShardedNavigationPage page) throws IOException {
        if (page instanceof ShardedNavigationPage.Nodes shard) {
            cache(nodes, shard.key(), shard);
            return;
        }
        if (!(page instanceof ShardedNavigationPage.Outgoing edges)) return;

        var key = edges.key();
        var source = new NavigationNodeRef(key.coordinate(), key.shard(), key.localNode());
        var from = node(source);
        for (var arc : edges.entries()) {
            checkpoint.run();
            var to = node(arc.target());
            try {
                arc.validateEndpoints(from.geometry(), to.geometry());
            } catch (IllegalArgumentException invalid) {
                throw new InvalidNavigationArtifactException("Invalid physical edge endpoints", invalid);
            }
            matchIncoming(arc.target(), source, to.incoming());
        }
    }

    private ShardedNavigationPage.Node node(NavigationNodeRef ref) throws IOException {
        var key = ShardedNavigationPage.Key.nodes(ref.page(), ref.shard());
        var shard = nodes.get(key);
        if (shard == null) {
            if (!(physical.read(key, checkpoint) instanceof ShardedNavigationPage.Nodes loaded))
                throw ShardedNavigationFile.invalid("Physical edge refers to a missing node shard");
            shard = loaded;
            cache(nodes, key, shard);
        }
        if (ref.localId() >= shard.size()) throw ShardedNavigationFile.invalid("Physical edge refers to a missing local node");
        return shard.entries().get(ref.localId());
    }

    private void matchIncoming(NavigationNodeRef target, NavigationNodeRef source, long count) throws IOException {
        long limit = Math.ceilDiv(count, ShardedNavigationPage.ADJACENCY_PER_PAGE);
        for (long lower = 0; lower < limit;) {
            long middle = lower + (limit - lower) / 2;
            long ordinal = middle * ShardedNavigationPage.ADJACENCY_PER_PAGE;
            var key = ShardedNavigationPage.Key.adjacency(target, ShardedNavigationPage.Kind.INCOMING, ordinal);
            var entry = incoming.get(key);
            if (entry == null) {
                if (!(physical.read(key, checkpoint) instanceof ShardedNavigationPage.Incoming page)
                        || page.size() != ShardedNavigationFile.continuationSize(count, ordinal))
                    throw ShardedNavigationFile.invalid("Missing incoming physical continuation");
                entry = new Incoming(page, physical.pageStorageOffset(key, checkpoint));
                cache(incoming, key, entry);
            }
            var refs = entry.page().entries();
            if (source.compareTo(refs.getFirst()) < 0) limit = middle;
            else if (source.compareTo(refs.getLast()) > 0) lower = middle + 1;
            else {
                int local = Collections.binarySearch(refs, source);
                if (local < 0) break;
                mark(entry.offset() + local);
                return;
            }
        }
        throw ShardedNavigationFile.invalid("Physical edge has no incoming relationship");
    }

    private void mark(long offset) throws IOException {
        // A page occupies more bytes than its number of entries, so the marker ranges cannot overlap.
        marker.clear();
        if (matched.read(marker, offset) == 1 && marker.get(0) != 0)
            throw ShardedNavigationFile.invalid("Duplicate outgoing physical relationship");
        marker.clear();
        marker.put((byte) 1).flip();
        reservation.writeSparse(matched, marker, offset, blockBytes);
    }

    private static <K, V> void cache(LinkedHashMap<K, V> cache, K key, V value) {
        cache.put(key, value);
        if (cache.size() > 48) cache.pollFirstEntry();
    }
}
