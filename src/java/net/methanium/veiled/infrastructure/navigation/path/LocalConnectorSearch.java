package net.methanium.veiled.infrastructure.navigation.path;

import java.io.IOException;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.PriorityQueue;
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

final class LocalConnectorSearch {
    record Attachment(CompiledPathNetwork.Point point, double cost) {}
    sealed interface Step {
        record Found(NavigationRoute route, Set<BlockPos> portals) implements Step {}
        record AwaitingPage(Key page) implements Step {}
        record Incomplete() implements Step {}
        record LimitReached() implements Step {}
        record Complete(List<Attachment> attachments) implements Step {}
    }

    private record Frontier(NavigationNodeRef node, double cost) {}
    private record Parent(NavigationNodeRef previous, List<Vec3> passage, List<BlockPos> portals, TraversalType traversal) {}
    private record Label(double cost, Vec3 position, Parent parent) {
        long retainedUnits() { return 4L + parent.passage().size() + parent.portals().size(); }
    }

    private final NavigationGraphAccess graph;
    private final PathSearchContext context;
    private final PathAttachmentPolicy policy;
    private final NavigationSeedValidator seeds;
    private final List<NavigationPageId> seedPages = new ArrayList<>();
    private final Map<NavigationNodeRef, Label> labels = new HashMap<>();
    private final Set<NavigationNodeRef> settled = new HashSet<>();
    private final PriorityQueue<Frontier> frontier = new PriorityQueue<>(Comparator.comparingDouble(Frontier::cost)
        .thenComparing(Frontier::node));

    private int seedPage, seedOffset;
    private long seedShard, edgeOffset, edgeCount;
    private Frontier expanding;
    private Extracting extracting;
    private long labelUnits;

    LocalConnectorSearch(NavigationGraphAccess graph, PathSearchContext context, PathAttachmentPolicy policy) {
        this.graph = graph;
        this.context = context;
        this.policy = policy;
        seeds = new NavigationSeedValidator(context.origin(), context.climbing(), context.seedGeometry(),
            context.boundary(), context.blocked());
        seedPages.addAll(NavigationSeedValidator.candidatePages(context.origin()));
    }

    Step advance(List<CompiledPathNetwork.Point> candidates, PathWork work) throws IOException {
        try {
            return advanceAvailable(candidates, work);
        } catch (NavigationPagePending pending) {
            return new Step.AwaitingPage(pending.key());
        }
    }

    private Step advanceAvailable(List<CompiledPathNetwork.Point> candidates, PathWork work) throws IOException {
        var seed = seed(work);
        if (seed != null) return seed;
        if (allSettled(candidates)) return complete(candidates);
        while (work.available()) {
            if (expanding == null) {
                var next = frontier.peek();
                if (next == null) return complete(candidates);

                if (settled.contains(next.node()) || next.cost() != labels.get(next.node()).cost()) {
                    work.take();
                    frontier.remove();
                    continue;
                }
                expanding = next;
                edgeOffset = 0;
            }

            var ref = expanding.node();
            var position = labels.get(ref).position();
            if (!settled.contains(ref)) {
                var node = graph.requireNode(ref);
                if (!node.geometry().position().equals(position)) throw new IOException("Connector endpoint mismatch");
                edgeCount = node.outgoing();
                work.take();
                frontier.remove();
                settled.add(ref);
                if (allSettled(candidates)) return complete(candidates);
            }

            if (edgeOffset == edgeCount) {
                expanding = null;
                continue;
            }
            if (!work.available()) break;

            var key = Key.adjacency(ref, ShardedNavigationPage.Kind.OUTGOING, edgeOffset);
            try (var lease = graph.require(key)) {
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
        while (seedPage < seedPages.size()) {
            if (!work.available()) return new Step.Incomplete();
            var page = seedPages.get(seedPage);
            var key = Key.nodes(page, seedShard);
            switch (graph.acquire(key)) {
                case NavigationPageLookup.Missing ignored -> { return new Step.AwaitingPage(key); }
                case NavigationPageLookup.Absent ignored -> {
                    work.take();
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

    private boolean relax(Vec3 position, NavigationPage.Arc arc) {
        double cost = expanding.cost() + arc.cost();
        var target = arc.target();
        var old = labels.get(target);
        if (cost > policy.maxCost() || settled.contains(target) || old != null && old.cost() <= cost
                || !arc.passage().stream().allMatch(this::inBounds)
                || !context.allows(position, arc.passage(), arc.portals())) return true;
        var parent = new Parent(expanding.node(), arc.passage(), arc.portals(), arc.traversal());
        return offer(target, new Label(cost, arc.passage().getLast(), parent));
    }

    private boolean offer(NavigationNodeRef ref, Label label) {
        if (!labels.containsKey(ref) && labels.size() == policy.labels() || frontier.size() == policy.frontier()) return false;
        var previous = labels.put(ref, label);
        labelUnits += label.retainedUnits() - (previous == null ? 0 : previous.retainedUnits());
        frontier.add(new Frontier(ref, label.cost()));
        return true;
    }

    private boolean allSettled(List<CompiledPathNetwork.Point> candidates) {
        for (var candidate : candidates) {
            if (!settled.contains(candidate.binding())) return false;
        }
        return true;
    }

    private Step complete(List<CompiledPathNetwork.Point> candidates) throws IOException {
        var attachments = new ArrayList<Attachment>(candidates.size());
        for (var point : candidates) {
            if (!settled.contains(point.binding())) continue;
            var label = labels.get(point.binding());
            if (!label.position().equals(point.position()))
                throw new IOException("Compiled path point binding mismatch");
            attachments.add(new Attachment(point, label.cost()));
        }
        return new Step.Complete(List.copyOf(attachments));
    }

    Step extract(NavigationNodeRef target, PathWork work) {
        if (extracting == null) extracting = new Extracting(target);
        while (extracting.current != null && work.take()) {
            var parent = labels.get(extracting.current).parent();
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
        long units = labelUnits + frontier.size() + settled.size() + seedPages.size();
        if (extracting != null) units += extracting.points.size() + extracting.types.size() + extracting.portals.size();
        return units;
    }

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
