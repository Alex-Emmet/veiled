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
import net.methanium.veiled.infrastructure.navigation.graph.NavigationNodeKind;
import net.methanium.veiled.infrastructure.navigation.graph.TraversalType;
import net.methanium.veiled.infrastructure.navigation.page.NavigationGraphAccess;
import net.methanium.veiled.infrastructure.navigation.page.NavigationNodeRef;
import net.methanium.veiled.infrastructure.navigation.page.NavigationPage;
import net.methanium.veiled.infrastructure.navigation.page.NavigationPageId;
import net.methanium.veiled.infrastructure.navigation.page.NavigationPageLookup;
import net.methanium.veiled.infrastructure.navigation.search.NavigationRoute;
import net.minecraft.core.BlockPos;
import net.minecraft.world.phys.Vec3;

final class LocalConnectorSearch {
    record Candidate(CompiledPathNetwork.Point point, double remainingCost) {}
    sealed interface Step {
        record Found(AttachmentScore score, NavigationRoute route, Set<BlockPos> portals) implements Step {}
        record AwaitingPage(NavigationPageId page) implements Step {}
        record Incomplete() implements Step {}
        record LimitReached() implements Step {}
        record NoAttachment() implements Step {}
    }

    private record Frontier(NavigationNodeRef node, double cost) {}
    private record Parent(NavigationNodeRef previous, List<Vec3> passage, List<BlockPos> portals, TraversalType traversal) {}
    private record Label(double cost, Vec3 position, Parent parent) {
        long retainedUnits() { return 4L + parent.passage().size() + parent.portals().size(); }
    }

    private final NavigationGraphAccess graph;
    private final PathSearchContext context;
    private final PathAttachmentPolicy policy;
    private final ConnectorSeeds seeds;
    private final List<Candidate> candidates;
    private final int firstCandidate;
    private final List<NavigationPageId> seedPages = new ArrayList<>();
    private final Map<NavigationNodeRef, Label> labels = new HashMap<>();
    private final Set<NavigationNodeRef> settled = new HashSet<>();
    private final PriorityQueue<Frontier> frontier = new PriorityQueue<>(Comparator.comparingDouble(Frontier::cost)
        .thenComparing(entry -> entry.node().page()).thenComparingInt(entry -> entry.node().localId()));

    private int seedPage, seedOffset, edgeOffset;
    private Frontier expanding;
    private Extracting extracting;
    private AttachmentScore best;
    private NavigationNodeRef winner;
    private long labelUnits;

    LocalConnectorSearch(NavigationGraphAccess graph, PathSearchContext context, PathAttachmentPolicy policy, List<Candidate> candidates) {
        this.graph = graph;
        this.context = context;
        this.policy = policy;
        this.candidates = candidates;
        seeds = new ConnectorSeeds(context);
        int first = 0;
        while (first < candidates.size() && !Double.isFinite(candidates.get(first).remainingCost())) first++;
        firstCandidate = first / policy.initialCandidates() * policy.initialCandidates();

        var origin = context.origin();
        var min = NavigationPageId.containing(origin.add(-ConnectorSeeds.RADIUS, -ConnectorSeeds.VERTICAL, -ConnectorSeeds.RADIUS));
        var max = NavigationPageId.containing(origin.add(ConnectorSeeds.RADIUS, ConnectorSeeds.VERTICAL, ConnectorSeeds.RADIUS));
        for (int x = min.x(); x <= max.x(); x++) {
            for (int z = min.z(); z <= max.z(); z++) {
                for (int y = min.y(); y <= max.y(); y++) seedPages.add(NavigationPageId.at(x, y, z));
            }
        }
    }

    Step advance(PathWork work) throws IOException {
        var seed = seed(work);
        if (seed != null) return seed;
        while (work.available()) {
            if (extracting != null) return extract(work);
            if (expanding == null) {
                var next = frontier.peek();
                if (next == null || best != null && next.cost() > best.connectorCost()) {
                    if (winner == null) chooseWidenedCandidate();
                    if (winner == null) return new Step.NoAttachment();
                    extracting = new Extracting(winner);
                    continue;
                }

                if (settled.contains(next.node()) || next.cost() != labels.get(next.node()).cost()) {
                    work.take();
                    frontier.remove();
                    continue;
                }
                expanding = next;
                edgeOffset = 0;
            }

            var ref = expanding.node();
            switch (graph.acquire(ref.page())) {
                case NavigationPageLookup.Missing(var page) -> { return new Step.AwaitingPage(page); }
                case NavigationPageLookup.Absent ignored -> throw new IOException("Connector references an absent page");
                case NavigationPageLookup.Failed(var page, var failure) -> throw pageFailure(page, failure);
                case NavigationPageLookup.Available(var lease) -> {
                    try (lease) {
                        if (ref.localId() >= lease.page().nodes().size())
                            throw new IOException("Connector references an absent node");
                        var node = lease.page().nodes().get(ref.localId());
                        var position = node.geometry().position();
                        if (!position.equals(labels.get(ref).position())) throw new IOException("Connector endpoint mismatch");
                        if (!settled.contains(ref)) {
                            work.take();
                            frontier.remove();
                            settled.add(ref);
                            evaluate(ref, firstCandidate, Math.min(firstCandidate + policy.initialCandidates(), candidates.size()));
                        }
                        if (best != null && expanding.cost() >= best.connectorCost()) {
                            expanding = null;
                            continue;
                        }
                        while (edgeOffset < node.outgoing().size() && work.take()) {
                            if (!relax(position, node.outgoing().get(edgeOffset++))) return new Step.LimitReached();
                        }
                        if (edgeOffset == node.outgoing().size()) expanding = null;
                    }
                }
            }
        }
        return new Step.Incomplete();
    }

    private Step seed(PathWork work) throws IOException {
        while (seedPage < seedPages.size()) {
            if (!work.available()) return new Step.Incomplete();
            var page = seedPages.get(seedPage);
            switch (graph.acquire(page)) {
                case NavigationPageLookup.Missing(var missing) -> { return new Step.AwaitingPage(missing); }
                case NavigationPageLookup.Absent ignored -> {
                    work.take();
                    seedPage++;
                }
                case NavigationPageLookup.Failed(var id, var failure) -> throw pageFailure(id, failure);
                case NavigationPageLookup.Available(var lease) -> {
                    boolean climbing = context.climbing();
                    try (lease) {
                        var nodes = lease.page().nodes();
                        while (seedOffset < nodes.size() && work.take()) {
                            var geometry = nodes.get(seedOffset++).geometry();
                            if ((geometry.kind() == NavigationNodeKind.LADDER) != climbing) continue;
                            var point = geometry.position();
                            var seed = seeds.to(point);
                            if (seed == null) continue;
                            var traversal = climbing ? TraversalType.CLIMB : TraversalType.WALK;
                            double cost = seed.passage().isEmpty() ? 0 : traversal.passageCost(context.origin(), seed.passage());
                            var parent = new Parent(null, seed.passage(), seed.portals(), traversal);
                            if (!offer(new NavigationNodeRef(page, geometry.id()), new Label(cost, point, parent)))
                                return new Step.LimitReached();
                        }
                        if (seedOffset == nodes.size()) {
                            seedPage++;
                            seedOffset = 0;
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

    private void evaluate(NavigationNodeRef ref, int first, int afterLast) throws IOException {
        var label = labels.get(ref);
        for (int i = first; i < afterLast; i++) {
            var candidate = candidates.get(i);
            if (!candidate.point().binding().equals(ref) || !Double.isFinite(candidate.remainingCost())) continue;
            if (!label.position().equals(candidate.point().position()))
                throw new IOException("Compiled path point binding mismatch");
            var score = new AttachmentScore(label.cost(), candidate.remainingCost(), candidate.point().id());
            if (best == null || score.compareTo(best) < 0) {
                best = score;
                winner = ref;
            }
        }
    }

    private void chooseWidenedCandidate() throws IOException {
        for (int first = firstCandidate + policy.initialCandidates(); first < candidates.size() && winner == null;
                first += policy.initialCandidates()) {
            int end = Math.min(first + policy.initialCandidates(), candidates.size());
            for (int i = first; i < end; i++) {
                var ref = candidates.get(i).point().binding();
                if (settled.contains(ref)) evaluate(ref, i, i + 1);
            }
        }
    }

    private Step extract(PathWork work) {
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
        return new Step.Found(best, route, Set.copyOf(extracting.portals));
    }

    private boolean inBounds(Vec3 point) {
        var origin = context.origin();
        return Math.abs(point.x - origin.x) <= policy.horizontal() && Math.abs(point.z - origin.z) <= policy.horizontal()
            && Math.abs(point.y - origin.y) <= policy.vertical();
    }

    long retainedUnits() {
        long units = labelUnits + frontier.size() + settled.size() + seedPages.size() + candidates.size();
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
