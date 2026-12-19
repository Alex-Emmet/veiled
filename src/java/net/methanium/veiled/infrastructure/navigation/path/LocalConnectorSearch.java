package net.methanium.veiled.infrastructure.navigation.path;

import java.io.IOException;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.HashSet;
import java.util.Map;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;
import net.methanium.veiled.debug.performance.PerformanceCounter;
import net.methanium.veiled.debug.performance.PerformanceRegistry;
import net.methanium.veiled.infrastructure.navigation.geometry.NavigationSeedValidator;
import net.methanium.veiled.spatial.navigation.page.NavigationNodeKind;
import net.methanium.veiled.spatial.navigation.TraversalType;
import net.methanium.veiled.infrastructure.navigation.page.NavigationGraphAccess;
import net.methanium.veiled.spatial.navigation.page.NavigationNodeRef;
import net.methanium.veiled.spatial.navigation.page.NavigationPage;
import net.methanium.veiled.spatial.navigation.page.NavigationPageId;
import net.methanium.veiled.infrastructure.navigation.page.NavigationPageLookup;
import net.methanium.veiled.infrastructure.navigation.page.NavigationPagePending;
import net.methanium.veiled.infrastructure.navigation.page.PagedNavigationFile;
import net.methanium.veiled.spatial.navigation.page.ShardedNavigationPage;
import net.methanium.veiled.spatial.navigation.page.ShardedNavigationPage.Key;
import net.methanium.veiled.spatial.navigation.NavigationRoute;
import net.minecraft.core.BlockPos;
import net.minecraft.world.phys.Vec3;

final class LocalConnectorSearch implements AutoCloseable {
    private static final int PAGE_BATCH_SIZE = 8;
    static final double NEARBY_RADIUS = 6;

    record Attachment(CompiledPathNetwork.Point point, double cost) {}
    record Connector(Attachment attachment, NavigationRoute route, Set<BlockPos> portals) {
        long retainedUnits() { return 4L + route.waypoints().size() + portals.size(); }
    }
    sealed interface Step {
        record Found(NavigationRoute route, Set<BlockPos> portals) implements Step {}
        record AwaitingPage(Set<Key> pages) implements Step {
            Key page() { return pages.iterator().next(); }
        }
        record Incomplete() implements Step {}
        record LimitReached() implements Step {}
        record Complete(List<Attachment> attachments, boolean exhausted) implements Step {}
    }

    record Frontier(NavigationNodeRef node, double cost, double priority) {}
    record Parent(NavigationNodeRef previous, List<Vec3> passage, List<BlockPos> portals, TraversalType traversal) {}
    record Label(double cost, Vec3 position, Parent parent) {}

    private final NavigationGraphAccess graph;
    private final PathSearchContext context;
    private final PathAttachmentPolicy policy;
    private final NavigationSeedValidator seeds;
    private List<Key> seedPages;
    private final boolean indexedSeeds;
    private final LocalConnectorStore store;

    private int seedPage, seedOffset;
    private long seedShard, edgeOffset, edgeCount;
    private long physicalSeedNodes;
    private Frontier expanding;
    private Extracting extracting;
    private final Map<CompiledPathNetwork.Point, Connector> walks = new HashMap<>();
    private final Set<CompiledPathNetwork.Point> walked = new HashSet<>();
    private List<CompiledPathNetwork.Point> walkTargets = List.of();
    private CompiledPathNetwork.Point pendingWalkPoint;
    private NavigationSeedValidator.Seed pendingWalk;
    private int walkOffset;
    private long walkUnits;
    private int walkChecks, walkReuses;
    private CompiledPathNetwork.Point exactSeed;
    private Targets targets;

    LocalConnectorSearch(NavigationGraphAccess graph, PathSearchContext context, PathAttachmentPolicy policy) {
        this.graph = graph;
        this.context = context;
        this.policy = policy;
        store = new LocalConnectorStore(policy.labels(), policy.frontier());
        seeds = new NavigationSeedValidator(context.origin(), context.climbing(), context.seedGeometry(),
            context.boundary(), context.blocked());
        indexedSeeds = graph instanceof NavigationGraphAccess.Sharded && PagedNavigationFile.seedIndex(graph.identity().formatVersion());
        seedPages = indexedSeeds ? NavigationSeedValidator.candidateSeedPages(context.origin(), context.climbing())
            : NavigationSeedValidator.candidatePages(context.origin()).stream().map(page -> Key.nodes(page, 0)).toList();
    }

    LocalConnectorSearch(NavigationGraphAccess graph, PathSearchContext context, PathAttachmentPolicy policy,
            CompiledPathNetwork.Point start) {
        this(graph, context, policy);
        seedPages = List.of();
        exactSeed = start;
    }

    Step advance(List<CompiledPathNetwork.Point> candidates, PathWork work) throws IOException {
        return advance(candidates, work, false, Double.POSITIVE_INFINITY);
    }

    Step advance(List<CompiledPathNetwork.Point> candidates, PathWork work, boolean first, double upperBound) throws IOException {
        return advance(candidates, work, first, upperBound, Map.of());
    }

    Step advance(List<CompiledPathNetwork.Point> candidates, PathWork work, boolean first, double upperBound,
            Map<CompiledPathNetwork.Point, Double> remaining) throws IOException {
        try {
            return advanceAvailable(candidates, work, first, upperBound, remaining);
        } catch (NavigationPagePending pending) {
            return awaitExpansion(pending.key(), work);
        }
    }

    private Step awaitExpansion(Key required, PathWork work) throws IOException {
        var missing = new LinkedHashSet<Key>();
        missing.add(required);
        // An adjacency transfer can include neighboring nodes' adjacency pages from the same shard.
        var requestedAdjacencyShards = new HashSet<Key>();
        if (required.kind().adjacency() && required.firstOrdinal() == 0)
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
            double upperBound, Map<CompiledPathNetwork.Point, Double> remaining) throws IOException {
        if (first) {
            var walking = advanceWalks(candidates, work, true);
            if (!(walking instanceof Step.Complete(var direct, var ignored)) || !direct.isEmpty()) return walking;
        }
        if (!store.advanceMaintenance(work)) return new Step.Incomplete();
        if (targets == null || !targets.matches(candidates, remaining)) targets = new Targets(candidates, remaining);
        if (!targets.prepare(work) || !store.advanceMaintenance(work)) return new Step.Incomplete();
        if (targets.finishing) return targets.result(work);
        var seed = seed(work);
        if (seed != null) return seed;
        if (targets.unsettled.isEmpty()) return targets.finish(work, true);
        if (first && targets.reached) return targets.finish(work, false);
        while (work.available()) {
            if (!store.advanceMaintenance(work) || !work.available()) return new Step.Incomplete();
            if (expanding == null) {
                var next = store.peek();
                if (next == null) return targets.finish(work, true);
                if (next.priority() > upperBound) return targets.finish(work, false);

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
                if (targets.unsettled.remove(ref)) {
                    targets.reached = true;
                    if (targets.unsettled.isEmpty() || first) return targets.finish(work, targets.unsettled.isEmpty());
                }
            }

            if (edgeOffset == edgeCount) {
                expanding = null;
                continue;
            }
            if (store.maintenancePending()) continue;
            if (!work.available()) break;

            var key = Key.adjacency(ref, ShardedNavigationPage.Kind.OUTGOING, edgeOffset);
            try (var lease = graph.require(key, work.checkpoint())) {
                var edges = lease.outgoing(ref, key.firstOrdinal());
                if (edges.size() != Math.min(edgeCount - key.firstOrdinal(), ShardedNavigationPage.ADJACENCY_PER_PAGE))
                    throw new IOException("Connector references an incomplete continuation");
                int offset = Math.toIntExact(edgeOffset - key.firstOrdinal());
                while (offset < edges.size() && !store.maintenancePending() && work.take()) {
                    relax(position, edges.get(offset++));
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
            if (!store.advanceMaintenance(work)) return new Step.Incomplete();
            if (!work.available()) return new Step.Incomplete();
            var group = seedPages.get(seedPage);
            var key = indexedSeeds ? Key.seeds(group.coordinate(), group.localNode(), seedShard) : Key.nodes(group.coordinate(), seedShard);
            if (indexedSeeds) PerformanceRegistry.shared.add(PerformanceCounter.NAVIGATION_SEED_INDEX_LOOKUPS, 1);
            switch (graph.acquire(key, work.checkpoint())) {
                case NavigationPageLookup.Missing ignored -> {
                    var missing = new LinkedHashSet<Key>();
                    missing.add(key);
                    for (int i = seedPage + 1; i < seedPages.size() && missing.size() < PAGE_BATCH_SIZE; i++)
                        addMissing(missing, seedPages.get(i), work);
                    return new Step.AwaitingPage(Collections.unmodifiableSet(missing));
                }
                case NavigationPageLookup.Absent ignored -> {
                    work.spend(1);
                    seedPage++;
                    seedShard = 0;
                }
                case NavigationPageLookup.Failed(var id, var failure) -> throw pageFailure(id, failure);
                case NavigationPageLookup.Available(var lease) -> {
                    try (lease) {
                        int count = indexedSeeds ? lease.seeds().size() : lease.nodeCount();
                        while (seedOffset < count && !store.maintenancePending() && work.take()) {
                            physicalSeedNodes++;
                            if (indexedSeeds) {
                                var seed = lease.seeds().get(seedOffset++);
                                offerSeed(seed.ref(), seed.position());
                            } else {
                                var geometry = lease.node(seedOffset++).geometry();
                                if ((geometry.kind() == NavigationNodeKind.LADDER) == context.climbing())
                                    offerSeed(new NavigationNodeRef(key.coordinate(), key.shard(), geometry.id()), geometry.position());
                            }
                        }
                        if (seedOffset == count) {
                            seedOffset = 0;
                            if (indexedSeeds && count == ShardedNavigationPage.ADJACENCY_PER_PAGE) {
                                seedShard += count;
                            } else if (!indexedSeeds && lease.mayHaveMoreNodes()) {
                                seedShard++;
                            } else {
                                seedPage++;
                                seedShard = 0;
                            }
                        }
                    }
                }
            }
        }
        return store.advanceMaintenance(work) ? null : new Step.Incomplete();
    }

    private void offerSeed(NavigationNodeRef ref, Vec3 point) throws IOException {
        var seed = seeds.to(point);
        if (seed == null) return;
        var parent = new Parent(null, seed.passage(), seed.portals(), seed.traversal());
        offer(ref, new Label(seed.cost(), point, parent));
    }

    long physicalSeedNodes() { return physicalSeedNodes; }

    private void relax(Vec3 position, NavigationPage.Arc arc) throws IOException {
        double cost = expanding.cost() + arc.cost();
        var target = arc.target();
        var old = store.get(target);
        if (cost > policy.maxCost() || store.settled(target) || old != null && old.cost() <= cost
                || !arc.passage().stream().allMatch(this::inBounds)
                || !context.allows(position, arc.passage(), arc.portals())) return;
        var parent = new Parent(expanding.node(), arc.passage(), arc.portals(), arc.traversal());
        offer(target, new Label(cost, arc.passage().getLast(), parent));
    }

    private void offer(NavigationNodeRef ref, Label label) throws IOException {
        store.offer(ref, label, label.cost() + targets.bound(label.position()));
    }

    Step advanceWalks(List<CompiledPathNetwork.Point> candidates, PathWork work, boolean first) throws IOException {
        if (context.climbing()) return new Step.Complete(List.of(), false);
        if (!walkTargets.equals(candidates)) {
            walkTargets = candidates;
            walkOffset = 0;
            pendingWalkPoint = null;
            pendingWalk = null;
        }
        while (walkOffset < candidates.size() && work.take()) {
            var point = candidates.get(walkOffset);
            if (walked.contains(point)) {
                walkReuses++;
            } else {
                if (!point.equals(pendingWalkPoint)) {
                    pendingWalkPoint = point;
                    pendingWalk = seeds.walk(point.position(), NEARBY_RADIUS);
                    walkChecks++;
                }
                if (pendingWalk != null && pendingWalk.cost() <= policy.maxCost()
                        && pendingWalk.passage().stream().allMatch(this::inBounds)) {
                    try {
                        var node = graph.requireNode(point.binding(), work.checkpoint()).geometry();
                        if (!node.position().equals(point.position())) throw new IOException("Compiled path point binding mismatch");
                        if (node.kind() == NavigationNodeKind.GROUND) {
                            var points = new ArrayList<Vec3>(pendingWalk.passage().size() + 1);
                            points.add(context.origin());
                            points.addAll(pendingWalk.passage());
                            var route = new NavigationRoute(points, Collections.nCopies(pendingWalk.passage().size(), pendingWalk.traversal()));
                            var connector = new Connector(new Attachment(point, pendingWalk.cost()), route, Set.copyOf(pendingWalk.portals()));
                            if (walkUnits + connector.retainedUnits() > policy.cumulativeWork()) return new Step.LimitReached();
                            walkUnits += connector.retainedUnits();
                            walks.put(point, connector);
                        }
                    } catch (NavigationPagePending pending) {
                        walkReuses++;
                        return new Step.AwaitingPage(Set.of(pending.key()));
                    }
                }
                walked.add(point);
                pendingWalkPoint = null;
                pendingWalk = null;
            }
            walkOffset++;
            var connector = walks.get(point);
            if (first && connector != null) return new Step.Complete(List.of(connector.attachment()), false);
        }
        if (walkOffset < candidates.size()) return new Step.Incomplete();
        return new Step.Complete(List.of(), false);
    }

    Step previewWalks(List<CompiledPathNetwork.Point> candidates, PathWork work) throws IOException {
        var result = advanceWalks(candidates, work, false);
        if (!(result instanceof Step.Complete)) return result;
        var available = new ArrayList<Attachment>();
        for (var point : candidates) {
            var connector = walks.get(point);
            if (connector != null) available.add(connector.attachment());
        }
        return new Step.Complete(List.copyOf(available), false);
    }

    int walkChecks() { return walkChecks; }
    int walkReuses() { return walkReuses; }

    private final class Targets {
        private static final int INDIVIDUAL_LIMIT = 128;

        private final List<CompiledPathNetwork.Point> points;
        private final Map<CompiledPathNetwork.Point, Double> remaining;
        private final Set<NavigationNodeRef> unsettled = new HashSet<>();
        private final Map<Vec3, Double> positions = new HashMap<>();
        private Vec3 min, max;
        private double lowestRemaining = Double.POSITIVE_INFINITY;
        private int prepared, outputOffset;
        private boolean initialized, reached, finishing, exhausted;
        private List<Attachment> output;

        Targets(List<CompiledPathNetwork.Point> points, Map<CompiledPathNetwork.Point, Double> remaining) {
            this.points = points;
            this.remaining = remaining;
        }

        boolean matches(List<CompiledPathNetwork.Point> candidates, Map<CompiledPathNetwork.Point, Double> costs) {
            return remaining == costs && (points == candidates || points.size() <= INDIVIDUAL_LIMIT && points.equals(candidates));
        }

        boolean prepare(PathWork work) throws IOException {
            if (initialized) return true;
            while (prepared < points.size() && work.take()) {
                var point = points.get(prepared++);
                if (store.settled(point.binding())) reached = true;
                else unsettled.add(point.binding());
                var position = point.position();
                double cost = remaining.getOrDefault(point, 0.0);
                if (points.size() <= INDIVIDUAL_LIMIT) positions.merge(position, cost, Math::min);
                else {
                    min = min == null ? position : new Vec3(Math.min(min.x, position.x), Math.min(min.y, position.y), Math.min(min.z, position.z));
                    max = max == null ? position : new Vec3(Math.max(max.x, position.x), Math.max(max.y, position.y), Math.max(max.z, position.z));
                    lowestRemaining = Math.min(lowestRemaining, cost);
                }
            }
            if (prepared != points.size()) return false;
            if (expanding != null && !store.settled(expanding.node())) expanding = null;
            store.beginReprioritize(this::bound);
            initialized = true;
            return true;
        }

        // Compiled physical arcs permit 1e-9 of distance rounding. The scale preserves the lower bound on grid-length arcs.
        double bound(Vec3 position) {
            if (min != null) {
                var nearest = new Vec3(Math.clamp(position.x, min.x, max.x), Math.clamp(position.y, min.y, max.y),
                    Math.clamp(position.z, min.z, max.z));
                return position.distanceTo(nearest) * (1 - 1e-6) + lowestRemaining;
            }
            if (positions.isEmpty()) return 0;
            double best = Double.POSITIVE_INFINITY;
            for (var target : positions.entrySet())
                best = Math.min(best, position.distanceTo(target.getKey()) * (1 - 1e-6) + target.getValue());
            return best;
        }

        Step finish(PathWork work, boolean exhausted) throws IOException {
            finishing = true;
            this.exhausted = exhausted;
            output = new ArrayList<>();
            return result(work);
        }

        Step result(PathWork work) throws IOException {
            while (outputOffset < points.size() && work.take()) {
                var point = points.get(outputOffset++);
                var direct = walks.get(point);
                if (unsettled.contains(point.binding())) {
                    if (direct != null) output.add(direct.attachment());
                    continue;
                }
                var label = store.get(point.binding());
                if (!label.position().equals(point.position())) throw new IOException("Compiled path point binding mismatch");
                output.add(direct != null && direct.attachment().cost() <= label.cost()
                    ? direct.attachment() : new Attachment(point, label.cost()));
            }
            if (outputOffset < points.size()) return new Step.Incomplete();
            var settled = Collections.unmodifiableList(output);
            output = null;
            finishing = false;
            outputOffset = 0;
            return new Step.Complete(settled, exhausted);
        }

        long retainedUnits() { return points.size() + positions.size() + unsettled.size() + (output == null ? 0 : output.size()); }
    }

    Step extract(Attachment attachment, PathWork work) throws IOException {
        var direct = walks.get(attachment.point());
        if (direct != null && direct.attachment().cost() == attachment.cost())
            return new Step.Found(direct.route(), direct.portals());
        var target = attachment.point().binding();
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
        var portals = Set.copyOf(extracting.portals);
        extracting = null;
        return new Step.Found(route, portals);
    }

    private boolean inBounds(Vec3 point) {
        return policy.contains(context.origin(), point);
    }

    long retainedUnits() {
        long units = store.retainedUnits() + seedPages.size();
        units += walkUnits + walked.size() + walkTargets.size();
        if (targets != null) units += targets.retainedUnits();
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
