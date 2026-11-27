package net.methanium.veiled.infrastructure.navigation.compilation;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.Iterator;
import java.util.List;
import java.util.TreeMap;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.Executor;
import net.methanium.veiled.debug.performance.PerformanceStage;
import net.methanium.veiled.debug.performance.PerformanceTimer;
import net.methanium.veiled.infrastructure.acoustic.compilation.AcousticSectionSnapshot;
import net.methanium.veiled.infrastructure.acoustic.compilation.CapturedAcousticSections;
import net.methanium.veiled.infrastructure.navigation.graph.NavigationNode;
import net.methanium.veiled.infrastructure.navigation.graph.TraversalType;
import net.methanium.veiled.infrastructure.navigation.page.NavigationNodeRef;
import net.methanium.veiled.infrastructure.navigation.page.NavigationPage;
import net.methanium.veiled.infrastructure.navigation.page.NavigationPageId;
import net.methanium.veiled.infrastructure.navigation.page.ShardedArcSpool;
import net.methanium.veiled.infrastructure.navigation.page.ShardedNavigationFile;
import net.methanium.veiled.infrastructure.navigation.page.ShardedNavigationPage;
import net.minecraft.core.BlockPos;
import net.minecraft.core.SectionPos;
import net.minecraft.world.phys.Vec3;

public final class ShardedPhysicalCompiler {
    private static final int TRAVERSAL_BATCH = 256;

    private ShardedPhysicalCompiler() {}

    public static String compile(CapturedMapGeometry geometry, Path target, Runnable checkpoint) throws IOException {
        return compile(geometry, target, null, checkpoint);
    }

    public static String compile(CapturedMapGeometry geometry, Path target, PinnedSamplingAnchors pinned, Runnable checkpoint)
            throws IOException {
        try (var scope = PerformanceTimer.start(PerformanceStage.NAVIGATION_COMPILE)) {
            var legacy = pinned == null ? new NavigationSamplingAnchors(geometry.definition()) : null;
            return ShardedNavigationFile.write(target, sink -> {
                var sections = PagedNavigationCompiler.orderedSections(geometry).iterator();
                while (sections.hasNext()) {
                    checkpoint.run();
                    var window = new NavigationCompileWindow(sections.next());
                    try (var arcs = new ShardedArcSpool(target.getParent())) {
                        var output = new WindowOutput(window, arcs, checkpoint);
                        var anchors = pinned == null ? legacy : pinned.window(window);
                        var traversal = NavigationGraphCompiler.startWindow(geometry, window, anchors, checkpoint, output);
                        boolean complete;
                        do {
                            checkpoint.run();
                            complete = traversal.advance(TRAVERSAL_BATCH);
                            output.flush();
                        } while (!complete);
                        output.write(sink);
                    }
                }
            }, checkpoint);
        } catch (UncheckedIOException failure) {
            throw failure.getCause();
        }
    }

    public static CompletableFuture<String> compileAsync(CapturedMapGeometry geometry, Path target,
            PinnedSamplingAnchors anchors, Executor cpu, Executor io, Runnable checkpoint) {
        return compileAsync(geometry, target, anchors, cpu, io, checkpoint, null);
    }

    public static CompletableFuture<String> compileAsync(CapturedMapGeometry geometry, Path target,
            PinnedSamplingAnchors anchors, Executor cpu, Executor io, Runnable checkpoint,
            java.util.function.Consumer<AutoCloseable> cleanupAdmission) {
        var work = new NavigationCompileSteps<String>(cpu, io, checkpoint, cleanupAdmission);
        var compilation = new PhysicalCompilation(geometry, target, anchors, work, checkpoint);
        work.io(compilation::open);
        return work.result();
    }

    private static final class PhysicalCompilation {
        private final CapturedMapGeometry source;
        private final Path target;
        private final PinnedSamplingAnchors anchors;
        private final NavigationCompileSteps<String> work;
        private final Runnable checkpoint;
        private Iterator<SectionPos> sections;
        private ShardedNavigationFile.PageWriter writer;
        private ShardedArcSpool arcs;
        private WindowOutput output;
        private NavigationGraphCompiler.WindowTraversal traversal;

        PhysicalCompilation(CapturedMapGeometry source, Path target, PinnedSamplingAnchors anchors,
                NavigationCompileSteps<String> work, Runnable checkpoint) {
            this.source = source;
            this.target = target;
            this.anchors = anchors;
            this.work = work;
            this.checkpoint = checkpoint;
        }

        private void open() throws IOException {
            writer = work.own(ShardedNavigationFile.openWriter(target, checkpoint));
            sections = source.sections() instanceof CapturedAcousticSections
                ? source.sections().keySet().stream().map(SectionPos::of).iterator()
                : PagedNavigationCompiler.orderedSections(source).iterator();
            loadWindow();
        }

        private void loadWindow() throws IOException {
            if (!sections.hasNext()) {
                String identity = writer.finish();
                work.close(writer);
                work.complete(identity);
                return;
            }

            var window = new NavigationCompileWindow(sections.next());
            // The section ring includes both the traversal halo and its collision padding.
            var snapshots = new HashMap<Long, AcousticSectionSnapshot>();
            for (long key : window.sections(source)) {
                checkpoint.run();
                snapshots.put(key, source.sections().get(key));
            }
            var geometry = new CapturedMapGeometry(source.definition(), snapshots);
            var windowAnchors = anchors.window(window);
            arcs = work.own(new ShardedArcSpool(target.getParent()));
            output = new WindowOutput(window, arcs, checkpoint);
            work.cpu(() -> {
                traversal = NavigationGraphCompiler.startWindow(geometry, window, windowAnchors, checkpoint, output);
                buildBatch();
            });
        }

        private void buildBatch() {
            boolean complete = traversal.advance(TRAVERSAL_BATCH);
            work.io(() -> writeBatch(complete));
        }

        private void writeBatch(boolean complete) throws IOException {
            output.flush();
            if (!complete) {
                work.cpu(this::buildBatch);
                return;
            }

            traversal = null;
            output.write(writer);
            output = null;
            work.close(arcs);
            arcs = null;
            loadWindow();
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
        private record Arc(OwnedNode source, OwnedNode target, NavigationNodeRef predecessor, NavigationPage.Arc outgoing) {}

        private final NavigationCompileWindow window;
        private final ShardedArcSpool arcs;
        private final Runnable checkpoint;
        private final TreeMap<NavigationPageId, List<NavigationNode>> coordinates = new TreeMap<>();
        private final List<Arc> pending = new ArrayList<>(TRAVERSAL_BATCH);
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

        @Override public boolean includesArc(NavigationNode from, NavigationNode to) {
            return owned[from.id()] != null || owned[to.id()] != null;
        }

        @Override public void arc(NavigationNode from, NavigationNode to, TraversalType traversal, double cost,
                List<Vec3> passage, List<BlockPos> doors) {
            var source = owned[from.id()];
            var target = owned[to.id()];
            var outgoing = source == null ? null : new NavigationPage.Arc(refs[to.id()], traversal, cost, passage, doors);
            pending.add(new Arc(source, target, refs[from.id()], outgoing));
        }

        void flush() throws IOException {
            for (var arc : pending) {
                checkpoint.run();
                var source = arc.source();
                if (source != null) {
                    source.lastArc = arcs.appendArc(source.lastArc, arc.outgoing());
                    source.outgoing++;
                }
                var target = arc.target();
                if (target != null) {
                    target.lastPredecessor = arcs.appendPredecessor(target.lastPredecessor, arc.predecessor());
                    target.incoming++;
                }
            }
            pending.clear();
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
