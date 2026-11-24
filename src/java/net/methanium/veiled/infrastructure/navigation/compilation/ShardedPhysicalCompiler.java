package net.methanium.veiled.infrastructure.navigation.compilation;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.TreeMap;
import net.methanium.veiled.debug.performance.PerformanceStage;
import net.methanium.veiled.debug.performance.PerformanceTimer;
import net.methanium.veiled.infrastructure.navigation.graph.NavigationNode;
import net.methanium.veiled.infrastructure.navigation.graph.TraversalType;
import net.methanium.veiled.infrastructure.navigation.page.NavigationNodeRef;
import net.methanium.veiled.infrastructure.navigation.page.NavigationPage;
import net.methanium.veiled.infrastructure.navigation.page.NavigationPageId;
import net.methanium.veiled.infrastructure.navigation.page.ShardedArcSpool;
import net.methanium.veiled.infrastructure.navigation.page.ShardedNavigationFile;
import net.methanium.veiled.infrastructure.navigation.page.ShardedNavigationPage;
import net.minecraft.core.BlockPos;
import net.minecraft.world.phys.Vec3;

public final class ShardedPhysicalCompiler {
    private ShardedPhysicalCompiler() {}

    public static String compile(CapturedMapGeometry geometry, Path target, Runnable checkpoint) throws IOException {
        try (var scope = PerformanceTimer.start(PerformanceStage.NAVIGATION_COMPILE)) {
            var anchors = new NavigationSamplingAnchors(geometry.definition());
            return ShardedNavigationFile.write(target, sink -> {
                var sections = PagedNavigationCompiler.orderedSections(geometry).iterator();
                while (sections.hasNext()) {
                    checkpoint.run();
                    var window = new NavigationCompileWindow(sections.next());
                    try (var arcs = new ShardedArcSpool(target.getParent())) {
                        var output = new WindowOutput(window, arcs, checkpoint);
                        NavigationGraphCompiler.compileWindow(geometry, window, anchors, checkpoint, output);
                        output.write(sink);
                    }
                }
            }, checkpoint);
        } catch (UncheckedIOException failure) {
            throw failure.getCause();
        }
    }

    private static final class OwnedNode {
        final NavigationNodeRef ref;
        final NavigationNode geometry;
        long outgoing, incoming;
        long lastArc = -1;
        long lastPredecessor = -1;

        OwnedNode(NavigationNodeRef ref, NavigationNode source) {
            this.ref = ref;
            geometry = new NavigationNode(ref.localId(), source.position(), source.kind());
        }
    }

    private static final class WindowOutput implements NavigationGraphCompiler.WindowOutput {
        private final NavigationCompileWindow window;
        private final ShardedArcSpool arcs;
        private final Runnable checkpoint;
        private final TreeMap<NavigationPageId, List<NavigationNode>> coordinates = new TreeMap<>();
        private NavigationNodeRef[] refs;
        private OwnedNode[] owned;

        WindowOutput(NavigationCompileWindow window, ShardedArcSpool arcs, Runnable checkpoint) {
            this.window = window;
            this.arcs = arcs;
            this.checkpoint = checkpoint;
        }

        @Override public void nodes(List<NavigationNode> nodes) {
            refs = new NavigationNodeRef[nodes.size()];
            owned = new OwnedNode[nodes.size()];
            for (var node : nodes) {
                var coordinate = NavigationPageId.containing(node.position());
                coordinates.computeIfAbsent(coordinate, ignored -> new ArrayList<>()).add(node);
            }
            for (var entry : coordinates.entrySet()) {
                checkpoint.run();
                var bucket = entry.getValue();
                bucket.sort(PagedNavigationCompiler.NODE_ORDER);
                boolean inWindow = window.owns(bucket.getFirst().position());
                for (int index = 0; index < bucket.size(); index++) {
                    var node = bucket.get(index);
                    var ref = new NavigationNodeRef(entry.getKey(), index / ShardedNavigationPage.NODES_PER_SHARD,
                        index % ShardedNavigationPage.NODES_PER_SHARD);
                    refs[node.id()] = ref;
                    if (inWindow) owned[node.id()] = new OwnedNode(ref, node);
                }
            }
        }

        @Override public Iterable<NavigationNode> sourceOrder(List<NavigationNode> nodes) {
            // Backward spool traversal restores canonical predecessor order.
            return () -> coordinates.descendingMap().values().stream().flatMap(bucket -> bucket.reversed().stream()).iterator();
        }

        @Override public void arc(NavigationNode from, NavigationNode to, TraversalType traversal, double cost,
                List<Vec3> passage, List<BlockPos> doors) {
            var source = owned[from.id()];
            var target = owned[to.id()];
            try {
                if (source != null) {
                    source.lastArc = arcs.appendArc(source.lastArc,
                        new NavigationPage.Arc(refs[to.id()], traversal, cost, passage, doors));
                    source.outgoing++;
                }
                if (target != null) {
                    target.lastPredecessor = arcs.appendPredecessor(target.lastPredecessor, refs[from.id()]);
                    target.incoming++;
                }
            } catch (IOException failure) {
                throw new UncheckedIOException(failure);
            }
        }

        void write(ShardedNavigationFile.PageSink sink) throws IOException {
            for (var entry : coordinates.entrySet()) {
                var bucket = entry.getValue();
                if (owned[bucket.getFirst().id()] == null) continue;
                int limit = ShardedNavigationPage.NODES_PER_SHARD;
                for (int first = 0; first < bucket.size();) {
                    int end = first + Math.min(limit, bucket.size() - first);
                    var nodes = new ArrayList<ShardedNavigationPage.Node>(end - first);
                    for (int index = first; index < end; index++) {
                        var node = owned[bucket.get(index).id()];
                        nodes.add(new ShardedNavigationPage.Node(node.geometry, node.outgoing, node.incoming));
                    }
                    sink.append(new ShardedNavigationPage.Nodes(ShardedNavigationPage.Key.nodes(entry.getKey(), first / limit), nodes));
                    for (int index = first; index < end; index++) writeAdjacency(owned[bucket.get(index).id()], sink);
                    first = end;
                }
            }
        }

        private void writeAdjacency(OwnedNode node, ShardedNavigationFile.PageSink sink) throws IOException {
            int limit = ShardedNavigationPage.ADJACENCY_PER_PAGE;
            long offset = node.lastArc;
            for (long first = 0; first < node.outgoing;) {
                int size = (int) Math.min(limit, node.outgoing - first);
                var slice = arcs.arcs(offset, size, checkpoint);
                var key = ShardedNavigationPage.Key.adjacency(node.ref, ShardedNavigationPage.Kind.OUTGOING, first);
                sink.append(new ShardedNavigationPage.Outgoing(key, slice.entries()));
                offset = slice.nextOffset();
                first += size;
            }

            offset = node.lastPredecessor;
            for (long first = 0; first < node.incoming;) {
                int size = (int) Math.min(limit, node.incoming - first);
                var slice = arcs.predecessors(offset, size, checkpoint);
                var key = ShardedNavigationPage.Key.adjacency(node.ref, ShardedNavigationPage.Kind.INCOMING, first);
                sink.append(new ShardedNavigationPage.Incoming(key, slice.entries()));
                offset = slice.nextOffset();
                first += size;
            }
        }
    }
}
