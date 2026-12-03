package net.methanium.veiled.infrastructure.navigation.compilation;

import java.io.IOException;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Optional;
import net.methanium.veiled.infrastructure.navigation.graph.NavigationNode;
import net.methanium.veiled.infrastructure.navigation.graph.NavigationNodeKind;
import net.methanium.veiled.infrastructure.navigation.page.NavigationNodeRef;
import net.methanium.veiled.infrastructure.navigation.page.NavigationPage;
import net.methanium.veiled.infrastructure.navigation.page.NavigationPageId;
import net.methanium.veiled.infrastructure.navigation.page.PagedNavigationFile;
import net.methanium.veiled.infrastructure.navigation.page.PhysicalArcRef;
import net.methanium.veiled.infrastructure.navigation.page.ShardedNavigationFile;
import net.methanium.veiled.infrastructure.navigation.page.ShardedNavigationPage;
import net.methanium.veiled.infrastructure.navigation.path.CompiledPathPiece;
import net.minecraft.world.phys.Vec3;

final class CompilationNavigationPages {
    @FunctionalInterface
    interface NodeVisitor { boolean visit(NavigationNodeRef ref, NavigationNode node) throws IOException; }
    @FunctionalInterface
    interface ArcVisitor { void visit(long ordinal, NavigationPage.Arc arc) throws IOException; }
    @FunctionalInterface
    interface PredecessorVisitor { void visit(NavigationNodeRef ref) throws IOException; }

    record Adjacency<T>(List<T> entries, long next, boolean exhausted) {}

    private static final int PAGE_CACHE_SIZE = 48;

    private final PagedNavigationFile legacy;
    private final ShardedNavigationFile sharded;
    private final Runnable checkpoint;
    private final LinkedHashMap<NavigationPageId, Optional<NavigationPage>> legacyPages = new LinkedHashMap<>(16, .75f, true);
    private final LinkedHashMap<ShardedNavigationPage.Key, ShardedNavigationPage> shards = new LinkedHashMap<>(16, .75f, true);
    private final LinkedHashMap<ShardedNavigationPage.Key, Long> offsets = new LinkedHashMap<>(16, .75f, true);

    CompilationNavigationPages(PagedNavigationFile file, Runnable checkpoint) {
        legacy = file;
        sharded = null;
        this.checkpoint = checkpoint;
    }

    CompilationNavigationPages(ShardedNavigationFile file, Runnable checkpoint) {
        legacy = null;
        sharded = file;
        this.checkpoint = checkpoint;
    }

    NavigationNodeRef exactGround(Vec3 point) throws IOException {
        return visitNodes(NavigationPageId.containing(point),
            (ref, node) -> node.kind() != NavigationNodeKind.GROUND || !point.equals(node.position()));
    }

    NavigationNodeRef visitNodes(NavigationPageId coordinate, NodeVisitor visitor) throws IOException {
        if (sharded == null) {
            var page = page(coordinate);
            if (page == null) return null;
            for (var entry : page.nodes()) {
                checkpoint.run();
                var node = entry.geometry();
                var ref = new NavigationNodeRef(coordinate, node.id());
                if (!visitor.visit(ref, node)) return ref;
            }
            return null;
        }

        for (long index = 0;; index++) {
            var page = shard(ShardedNavigationPage.Key.nodes(coordinate, index));
            if (page == null) return null;
            var nodes = (ShardedNavigationPage.Nodes) page;
            for (var entry : nodes.entries()) {
                checkpoint.run();
                var node = entry.geometry();
                var ref = new NavigationNodeRef(coordinate, index, node.id());
                if (!visitor.visit(ref, node)) return ref;
            }
        }
    }

    void visitOutgoing(NavigationNodeRef ref, ArcVisitor visitor) throws IOException {
        if (sharded == null) {
            var arcs = legacyNode(ref).outgoing();
            for (int ordinal = 0; ordinal < arcs.size(); ordinal++) visitor.visit(ordinal, arcs.get(ordinal));
            return;
        }

        long count = shardedNode(ref).outgoing();
        for (long first = 0; first < count;) {
            var page = (ShardedNavigationPage.Outgoing) adjacency(ref, ShardedNavigationPage.Kind.OUTGOING, first, count);
            for (int offset = 0; offset < page.size(); offset++) visitor.visit(first + offset, page.entries().get(offset));
            first += page.size();
        }
    }

    void visitIncoming(NavigationNodeRef ref, PredecessorVisitor visitor) throws IOException {
        if (sharded == null) {
            for (var predecessor : legacyNode(ref).incoming()) visitor.visit(predecessor);
            return;
        }

        long count = shardedNode(ref).incoming();
        for (long first = 0; first < count;) {
            var page = (ShardedNavigationPage.Incoming) adjacency(ref, ShardedNavigationPage.Kind.INCOMING, first, count);
            for (var predecessor : page.entries()) visitor.visit(predecessor);
            first += page.size();
        }
    }

    Adjacency<NavigationPage.Arc> outgoing(NavigationNodeRef ref, long first) throws IOException {
        if (sharded == null) {
            var arcs = legacyNode(ref).outgoing();
            int next = Math.min(arcs.size(), Math.toIntExact(first) + PhysicalRouteSearchState.BATCH);
            return new Adjacency<>(arcs.subList(Math.toIntExact(first), next), next, next == arcs.size());
        }

        long count = shardedNode(ref).outgoing();
        if (first == count) return new Adjacency<>(List.of(), first, true);
        var page = (ShardedNavigationPage.Outgoing) adjacency(ref, ShardedNavigationPage.Kind.OUTGOING, first, count);
        long next = first + page.size();
        return new Adjacency<>(page.entries(), next, next == count);
    }

    NavigationNode node(NavigationNodeRef ref) throws IOException {
        return sharded == null ? legacyNode(ref).geometry() : shardedNode(ref).geometry();
    }

    Adjacency<NavigationNodeRef> incoming(NavigationNodeRef ref, long first) throws IOException {
        long count = shardedNode(ref).incoming();
        if (first == count) return new Adjacency<>(List.of(), first, true);
        var page = (ShardedNavigationPage.Incoming) adjacency(ref, ShardedNavigationPage.Kind.INCOMING, first, count);
        long next = first + page.size();
        return new Adjacency<>(page.entries(), next, next == count);
    }

    ShardedNavigationPage.Nodes nodes(NavigationPageId coordinate, long index) throws IOException {
        return (ShardedNavigationPage.Nodes) shard(ShardedNavigationPage.Key.nodes(coordinate, index));
    }

    private ShardedNavigationPage adjacency(NavigationNodeRef ref, ShardedNavigationPage.Kind kind, long first, long count)
            throws IOException {
        var page = shard(ShardedNavigationPage.Key.adjacency(ref, kind, first));
        if (page == null || page.size() != Math.min(count - first, ShardedNavigationPage.ADJACENCY_PER_PAGE))
            throw new IOException("Missing staged physical adjacency continuation");
        return page;
    }

    long offset(NavigationNodeRef ref) throws IOException {
        var key = ShardedNavigationPage.Key.nodes(ref.page(), ref.shard());
        var cached = offsets.get(key);
        if (cached != null) return cached;
        long offset = sharded == null ? legacy.pageStorageOffset(ref.page(), checkpoint)
            : sharded.nodeShardStorageOffset(ref.page(), ref.shard(), checkpoint);
        store(offsets, key, offset);
        return offset;
    }

    NavigationPageId atOrAfter(NavigationPageId id) throws IOException {
        return sharded == null ? legacy.pageIdAtOrAfter(id, checkpoint) : sharded.coordinateAtOrAfter(id, checkpoint);
    }

    void emit(PhysicalArcRef witness, PathNetworkCompiler.RouteSink sink) throws IOException {
        if (sharded == null) {
            var node = legacyNode(witness.from());
            var arc = node.outgoing().get(Math.toIntExact(witness.outgoingOrdinal()));
            sink.accept(witness, new CompiledPathPiece(node.geometry().position(), arc.traversal(), arc.cost(), arc.passage(), arc.portals()));
        } else {
            sink.accept(witness, sharded.arc(witness, checkpoint).piece());
        }
    }

    private NavigationPage page(NavigationPageId id) throws IOException {
        var cached = legacyPages.get(id);
        if (cached != null) return cached.orElse(null);
        var loaded = legacy.page(id, checkpoint);
        store(legacyPages, id, Optional.ofNullable(loaded));
        return loaded;
    }

    private NavigationPage.Node legacyNode(NavigationNodeRef ref) throws IOException {
        if (ref.shard() != 0) throw new IOException("Historical navigation does not support sharded node references");
        var page = page(ref.page());
        if (page == null || ref.localId() >= page.nodes().size()) {
            throw new IOException("Staged navigation contains a missing node reference");
        }
        return page.nodes().get(ref.localId());
    }

    private ShardedNavigationPage shard(ShardedNavigationPage.Key key) throws IOException {
        var cached = shards.get(key);
        if (cached != null) return cached;
        var loaded = sharded.read(key, checkpoint);
        if (loaded != null) store(shards, key, loaded);
        return loaded;
    }

    private ShardedNavigationPage.Node shardedNode(NavigationNodeRef ref) throws IOException {
        var key = ShardedNavigationPage.Key.nodes(ref.page(), ref.shard());
        if (!(shard(key) instanceof ShardedNavigationPage.Nodes nodes) || ref.localId() >= nodes.size())
            throw new IOException("Staged navigation contains a missing node shard or reference");
        return nodes.entries().get(ref.localId());
    }

    private static <K, V> void store(LinkedHashMap<K, V> cache, K key, V value) {
        if (cache.size() == PAGE_CACHE_SIZE) cache.pollFirstEntry();
        cache.put(key, value);
    }
}
