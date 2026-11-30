package net.methanium.veiled.infrastructure.navigation.path;

import java.io.IOException;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashSet;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;
import net.methanium.veiled.infrastructure.navigation.geometry.NavigationSeedValidator;
import net.methanium.veiled.infrastructure.navigation.graph.NavigationNodeKind;
import net.methanium.veiled.infrastructure.navigation.graph.TraversalType;
import net.methanium.veiled.infrastructure.navigation.page.NavigationGraphAccess;
import net.methanium.veiled.infrastructure.navigation.page.NavigationNodeRef;
import net.methanium.veiled.infrastructure.navigation.page.NavigationPage;
import net.methanium.veiled.infrastructure.navigation.page.NavigationPageId;
import net.methanium.veiled.infrastructure.navigation.page.NavigationPageLookup;
import net.methanium.veiled.infrastructure.navigation.page.NavigationPagePending;
import net.methanium.veiled.infrastructure.navigation.page.ShardedNavigationPage;
import net.methanium.veiled.infrastructure.navigation.page.ShardedNavigationPage.Key;
import net.methanium.veiled.infrastructure.navigation.search.NavigationRoute;
import net.minecraft.core.BlockPos;
import net.minecraft.world.phys.Vec3;

final class LocalConnectorSearch implements AutoCloseable {
    private static final int PAGE_BATCH_SIZE = 8;

    record Attachment(CompiledPathNetwork.Point point, double cost) {}
    private record Direct(Attachment attachment, NavigationSeedValidator.Seed seed) {}
    sealed interface Step {
        record Found(NavigationRoute route, Set<BlockPos> portals) implements Step {}
        record AwaitingPage(Set<Key> pages) implements Step {
            Key page() { return pages.iterator().next(); }
        }
        record Incomplete() implements Step {}
        record LimitReached() implements Step {}
        record Complete(List<Attachment> attachments, boolean exhausted) implements Step {}
    }

    record Frontier(NavigationNodeRef node, double cost) {}
    record Parent(NavigationNodeRef previous, List<Vec3> passage, List<BlockPos> portals, TraversalType traversal) {}
    record Label(double cost, Vec3 position, Parent parent) {
        long retainedUnits() { return 4L + parent.passage().size() + parent.portals().size(); }
    }

    private final NavigationGraphAccess graph;
    private final PathSearchContext context;
    private final PathAttachmentPolicy policy;
    private final NavigationSeedValidator seeds;
    private final List<NavigationPageId> seedPages = new ArrayList<>();
    private final LocalConnectorStore store;

    private int seedPage, seedOffset;
    private long seedShard, edgeOffset, edgeCount;
    private Frontier expanding;
    private Extracting extracting;
    private Direct direct;
    private CompiledPathNetwork.Point exactSeed;

    LocalConnectorSearch(NavigationGraphAccess graph, PathSearchContext context, PathAttachmentPolicy policy) {
        this.graph = graph;
        this.context = context;
        this.policy = policy;
        store = new LocalConnectorStore(policy.labels(), policy.frontier());
        seeds = new NavigationSeedValidator(context.origin(), context.climbing(), context.seedGeometry(),
            context.boundary(), context.blocked());
        seedPages.addAll(NavigationSeedValidator.candidatePages(context.origin()));
    }

    LocalConnectorSearch(NavigationGraphAccess graph, PathSearchContext context, PathAttachmentPolicy policy,
            CompiledPathNetwork.Point start) {
        this(graph, context, policy);
        seedPages.clear();
        exactSeed = start;
    }

    Step advance(List<CompiledPathNetwork.Point> candidates, PathWork work) throws IOException {
        return advance(candidates, work, false, Double.POSITIVE_INFINITY);
    }

    Step advance(List<CompiledPathNetwork.Point> candidates, PathWork work, boolean first, double upperBound) throws IOException {
        try {
            return advanceAvailable(candidates, work, first, upperBound);
        } catch (NavigationPagePending pending) {
            return awaitExpansion(pending.key(), work);
        }
    }

    private Step awaitExpansion(Key required, PathWork work) throws IOException {
        var missing = new LinkedHashSet<Key>();
        missing.add(required);
        // An adjacency transfer can include neighboring nodes' adjacency pages from the same shard.
        var requestedAdjacencyShards = new HashSet<Key>();
        if (required.kind() != ShardedNavigationPage.Kind.NODES && required.firstOrdinal() == 0)
            requestedAdjacencyShards.add(Key.nodes(required.coordinate(), required.shard()));
        for (var entry : store.leadingEntries(PAGE_BATCH_SIZE)) {
            if (missing.size() == PAGE_BATCH_SIZE || !work.hasTime()) break;
            var node = entry.node();
            if (store.settled(node) || store.get(node).cost() != entry.cost()) continue;

            var key = Key.nodes(node.page(), node.shard());
            switch (graph.acquire(key, work.checkpoint())) {
                case NavigationPageLookup.Available(var lease) -> {
                    try (lease) {
                        if (!requestedAdjacencyShards.contains(key) && node.localId() < lease.nodeCount()
                                && lease.node(node.localId()).outgoing() > 0
                                && addMissing(missing, Key.adjacency(node, ShardedNavigationPage.Kind.OUTGOING, 0), work))
                            requestedAdjacencyShards.add(key);
                    }
                }
                case NavigationPageLookup.Missing ignored -> missing.add(key);
                default -> {}
            }
        }
        return new Step.AwaitingPage(Collections.unmodifiableSet(missing));
    }

    private boolean addMissing(Set<Key> missing, Key key, PathWork work) {
        if (missing.contains(key)) return false;
        return switch (graph.acquire(key, work.checkpoint())) {
            case NavigationPageLookup.Available(var lease) -> {
                lease.close();
                yield false;
            }
            case NavigationPageLookup.Missing ignored -> missing.add(key);
            default -> false;
        };
    }

    private Step advanceAvailable(List<CompiledPathNetwork.Point> candidates, PathWork work, boolean first,
            double upperBound) throws IOException {
        if (first && seedPage < seedPages.size() && work.available() && !context.climbing()) {
            for (var point : candidates) {
                work.checkpoint().run();
                if (point.position().equals(context.origin())) continue;
                var connector = seeds.to(point.position());
                if (connector == null) continue;

                try {
                    var node = graph.requireNode(point.binding(), work.checkpoint()).geometry();
                    if (node.kind() != NavigationNodeKind.GROUND || !node.position().equals(point.position()))
                        throw new IOException("Compiled path point binding mismatch");
                } catch (NavigationPagePending pending) {
                    return new Step.AwaitingPage(Set.of(pending.key()));
                }
                work.spend(1);
                direct = new Direct(new Attachment(point, connector.cost()), connector);
                return new Step.Complete(List.of(direct.attachment()), false);
            }
        }
        var seed = seed(work);
        if (seed != null) return seed;
        var attachments = attachments(candidates);
        if (attachments.size() == candidates.size()) return new Step.Complete(attachments, true);
        if (first && !attachments.isEmpty()) return new Step.Complete(attachments, false);
        while (work.available()) {
            if (expanding == null) {
                var next = store.peek();
                if (next == null) return new Step.Complete(attachments(candidates), true);
                if (next.cost() > upperBound) return new Step.Complete(attachments(candidates), false);

                if (store.settled(next.node()) || next.cost() != store.get(next.node()).cost()) {
                    work.spend(1);
                    store.remove();
                    continue;
                }
                expanding = next;
                edgeOffset = 0;
            }

            var ref = expanding.node();
            var position = store.get(ref).position();
            if (!store.settled(ref)) {
                var node = graph.requireNode(ref, work.checkpoint());
                if (!node.geometry().position().equals(position)) throw new IOException("Connector endpoint mismatch");
                edgeCount = node.outgoing();
                work.spend(1);
                store.remove();
                store.settle(ref);
                if (candidates.stream().anyMatch(point -> point.binding().equals(ref))) {
                    attachments = attachments(candidates);
                    if (attachments.size() == candidates.size()) return new Step.Complete(attachments, true);
                    if (first) return new Step.Complete(attachments, false);
                }
            }

            if (edgeOffset == edgeCount) {
                expanding = null;
                continue;
            }
            if (!work.available()) break;

            var key = Key.adjacency(ref, ShardedNavigationPage.Kind.OUTGOING, edgeOffset);
            try (var lease = graph.require(key, work.checkpoint())) {
                var edges = lease.outgoing(ref, key.firstOrdinal());
                if (edges.size() != Math.min(edgeCount - key.firstOrdinal(), ShardedNavigationPage.ADJACENCY_PER_PAGE))
                    throw new IOException("Connector references an incomplete continuation");
                int offset = Math.toIntExact(edgeOffset - key.firstOrdinal());
                while (offset < edges.size() && work.take()) {
                    if (!relax(position, edges.get(offset++))) return new Step.LimitReached();
                    edgeOffset++;
                }
            }
        }
        return new Step.Incomplete();
    }

    private Step seed(PathWork work) throws IOException {
        if (exactSeed != null) {
            if (!work.take()) return new Step.Incomplete();
            var parent = new Parent(null, List.of(), List.of(), TraversalType.WALK);
            offer(exactSeed.binding(), new Label(0, exactSeed.position(), parent));
            exactSeed = null;
        }
        while (seedPage < seedPages.size()) {
            if (!work.available()) return new Step.Incomplete();
            var page = seedPages.get(seedPage);
            var key = Key.nodes(page, seedShard);
            switch (graph.acquire(key, work.checkpoint())) {
                case NavigationPageLookup.Missing ignored -> {
                    var missing = new LinkedHashSet<Key>();
                    missing.add(key);
                    for (int i = seedPage + 1; i < seedPages.size() && missing.size() < PAGE_BATCH_SIZE; i++)
                        addMissing(missing, Key.nodes(seedPages.get(i), 0), work);
                    return new Step.AwaitingPage(Collections.unmodifiableSet(missing));
                }
                case NavigationPageLookup.Absent ignored -> {
                    work.spend(1);
                    seedPage++;
                    seedShard = 0;
                }
                case NavigationPageLookup.Failed(var id, var failure) -> throw pageFailure(id, failure);
                case NavigationPageLookup.Available(var lease) -> {
                    boolean climbing = context.climbing();
                    try (lease) {
                        while (seedOffset < lease.nodeCount() && work.take()) {
                            var geometry = lease.node(seedOffset++).geometry();
                            if ((geometry.kind() == NavigationNodeKind.LADDER) != climbing) continue;
                            var point = geometry.position();
                            var seed = seeds.to(point);
                            if (seed == null) continue;
                            var parent = new Parent(null, seed.passage(), seed.portals(), seed.traversal());
                            if (!offer(new NavigationNodeRef(page, seedShard, geometry.id()), new Label(seed.cost(), point, parent)))
                                return new Step.LimitReached();
                        }
                        if (seedOffset == lease.nodeCount()) {
                            seedOffset = 0;
                            if (lease.mayHaveMoreNodes()) seedShard++;
                            else {
                                seedPage++;
                                seedShard = 0;
                            }
                        }
                    }
                }
            }
        }
        return null;
    }

    private boolean relax(Vec3 position, NavigationPage.Arc arc) throws IOException {
        double cost = expanding.cost() + arc.cost();
        var target = arc.target();
        var old = store.get(target);
        if (cost > policy.maxCost() || store.settled(target) || old != null && old.cost() <= cost
                || !arc.passage().stream().allMatch(this::inBounds)
                || !context.allows(position, arc.passage(), arc.portals())) return true;
        var parent = new Parent(expanding.node(), arc.passage(), arc.portals(), arc.traversal());
        return offer(target, new Label(cost, arc.passage().getLast(), parent));
    }

    private boolean offer(NavigationNodeRef ref, Label label) throws IOException {
        store.offer(ref, label);
        return true;
    }

    List<Attachment> attachments(List<CompiledPathNetwork.Point> candidates) throws IOException {
        var attachments = new ArrayList<Attachment>(candidates.size());
        for (var point : candidates) {
            boolean directPoint = direct != null && direct.attachment().point().equals(point);
            if (!store.settled(point.binding())) {
                if (directPoint) attachments.add(direct.attachment());
                continue;
            }
            var label = store.get(point.binding());
            if (!label.position().equals(point.position()))
                throw new IOException("Compiled path point binding mismatch");
            attachments.add(directPoint && direct.attachment().cost() < label.cost()
                ? direct.attachment() : new Attachment(point, label.cost()));
        }
        return List.copyOf(attachments);
    }

    Step extract(NavigationNodeRef target, PathWork work) throws IOException {
        if (direct != null && direct.attachment().point().binding().equals(target)
                && (!store.settled(target) || direct.attachment().cost() <= store.get(target).cost())) {
            var seed = direct.seed();
            var points = new ArrayList<Vec3>(seed.passage().size() + 1);
            points.add(context.origin());
            points.addAll(seed.passage());
            var route = new NavigationRoute(points, Collections.nCopies(seed.passage().size(), seed.traversal()));
            return new Step.Found(route, Set.copyOf(seed.portals()));
        }
        if (extracting == null) extracting = new Extracting(target);
        while (extracting.current != null && work.take()) {
            var parent = store.get(extracting.current).parent();
            var passage = parent.passage();
            if (extracting.points.size() + passage.size() >= NavigationRoute.MAX_WAYPOINTS) return new Step.LimitReached();
            for (int i = passage.size() - 1; i >= 0; i--) {
                extracting.points.addFirst(passage.get(i));
                extracting.types.addFirst(parent.traversal());
            }
            extracting.portals.addAll(parent.portals());
            extracting.current = parent.previous();
        }
        if (extracting.current != null) return new Step.Incomplete();
        extracting.points.addFirst(context.origin());
        var route = new NavigationRoute(List.copyOf(extracting.points), List.copyOf(extracting.types));
        return new Step.Found(route, Set.copyOf(extracting.portals));
    }

    private boolean inBounds(Vec3 point) {
        var origin = context.origin();
        return Math.abs(point.x - origin.x) <= policy.horizontal() && Math.abs(point.z - origin.z) <= policy.horizontal()
            && Math.abs(point.y - origin.y) <= policy.vertical();
    }

    long retainedUnits() {
        long units = store.retainedUnits() + seedPages.size();
        if (direct != null) units += 4L + direct.seed().passage().size() + direct.seed().portals().size();
        if (extracting != null) units += extracting.points.size() + extracting.types.size() + extracting.portals.size();
        return units;
    }

    @Override public void close() throws IOException { store.close(); }

    private static IOException pageFailure(NavigationPageId page, Throwable failure) {
        return new IOException("Connector page " + page.value() + " failed", failure);
    }

    private static final class Extracting {
        private final ArrayDeque<Vec3> points = new ArrayDeque<>();
        private final ArrayDeque<TraversalType> types = new ArrayDeque<>();
        private final Set<BlockPos> portals = new HashSet<>();
        private NavigationNodeRef current;

        private Extracting(NavigationNodeRef current) { this.current = current; }
    }
}
