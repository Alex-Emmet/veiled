package net.methanium.veiled.infrastructure.navigation.path;

import java.io.IOException;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import net.methanium.veiled.infrastructure.navigation.graph.NavigationNodeKind;
import net.methanium.veiled.infrastructure.navigation.page.NavigationGraphAccess;
import net.methanium.veiled.infrastructure.navigation.page.NavigationNodeRef;
import net.methanium.veiled.infrastructure.navigation.page.NavigationPageId;
import net.methanium.veiled.infrastructure.navigation.page.NavigationPageLookup;
import net.methanium.veiled.infrastructure.navigation.page.ShardedNavigationPage.Key;
import net.methanium.veiled.infrastructure.navigation.search.NavigationRoute;
import net.minecraft.core.BlockPos;
import net.minecraft.world.phys.Vec3;

final class RoadDetour implements AutoCloseable {
    private static final PathAttachmentPolicy POLICY = new PathAttachmentPolicy(16, 5, 24, 256, 512, 1, 768);
    private static final int MAX_PAGE_WAITS = 4;

    record Replacement(PathPassage.Id id, NavigationRoute route, double cost) {
        boolean replaces(PathPassage passage) { return id.equals(passage.id()); }
    }

    private final NavigationGraphAccess graph;
    private final PathSearchContext context;
    private PathPassage blocked;
    private LocalConnectorSearch search;
    private CompiledPathNetwork.Point start, end;
    private Replacement replacement;
    private long shard;
    private Key waitingWitness;
    private int offset, waits, remaining = POLICY.cumulativeWork();
    private boolean attempted, active, witnessExhausted;
    private double cost = Double.NaN;

    RoadDetour(NavigationGraphAccess graph, PathSearchContext context) {
        this.graph = graph;
        this.context = context;
    }

    void consider(PathPassage passage) {
        if (blocked == null && eligible(passage)) blocked = passage;
    }

    boolean begin(PathPassage passage) {
        if (!eligible(passage)) return false;
        blocked = passage;
        return begin();
    }

    private boolean eligible(PathPassage passage) {
        return !attempted && passage.paged() && !passage.terminal()
            && passage.from().distanceTo(passage.to()) <= POLICY.horizontal();
    }

    boolean begin() {
        if (attempted || blocked == null) return false;
        attempted = true;
        active = true;
        return true;
    }

    boolean active() { return active; }
    Replacement replacement() { return replacement; }

    PathJourneyPlanner.Result advance(PathWork work) throws IOException {
        if (remaining == 0) return finish(null);
        if (!work.available()) return new PathJourneyPlanner.Result.Incomplete();

        int budget = Math.min(remaining, work.remaining());
        var slice = new PathWork(budget);
        try {
            if (start == null) {
                start = witness(blocked.from(), slice);
                if (start == null) return witnessPending();
                shard = 0;
                offset = 0;
            }
            if (end == null) {
                end = witness(blocked.to(), slice);
                if (end == null) return witnessPending();
                var origin = new PathSearchContext(start.position(), false, context.blocked(), context.seedGeometry(), context.boundary());
                search = new LocalConnectorSearch(graph, origin, POLICY, start);
            }
            if (!Double.isFinite(cost)) {
                switch (search.advance(List.of(end), slice)) {
                    case LocalConnectorSearch.Step.AwaitingPage(var pages) -> { return await(pages); }
                    case LocalConnectorSearch.Step.Incomplete ignored -> { return new PathJourneyPlanner.Result.Incomplete(); }
                    case LocalConnectorSearch.Step.Complete(var entries, var exhausted) -> {
                        if (entries.isEmpty()) return finish(null);
                        cost = entries.getFirst().cost();
                    }
                    default -> { return finish(null); }
                }
            }
            return switch (search.extract(end.binding(), slice)) {
                case LocalConnectorSearch.Step.Found(var route, var portals) -> {
                    // Keep the published road-tail lower bounds valid when a detour is shorter.
                    yield finish(new Replacement(blocked.id(), route, Math.max(blocked.cost(), cost)));
                }
                case LocalConnectorSearch.Step.Incomplete ignored -> new PathJourneyPlanner.Result.Incomplete();
                default -> finish(null);
            };
        } finally {
            int used = budget - slice.remaining();
            remaining -= used;
            work.spend(used);
        }
    }

    private CompiledPathNetwork.Point witness(Vec3 position, PathWork work) throws IOException {
        waitingWitness = null;
        var block = BlockPos.containing(position);
        if (context.blocked().contains(block) || context.blocked().contains(block.above())
                || !context.allows(position, List.of(), List.of())) {
            witnessExhausted = true;
            return null;
        }
        var page = NavigationPageId.containing(position);
        while (work.available()) {
            var key = Key.nodes(page, shard);
            switch (graph.acquire(key)) {
                case NavigationPageLookup.Missing ignored -> { waitingWitness = key; return null; }
                case NavigationPageLookup.Absent ignored -> { witnessExhausted = true; return null; }
                case NavigationPageLookup.Failed(var id, var failure) -> throw new IOException("Detour witness page " + id + " failed", failure);
                case NavigationPageLookup.Available(var lease) -> {
                    try (lease) {
                        while (offset < lease.nodeCount() && work.take()) {
                            var node = lease.node(offset++).geometry();
                            if (node.kind() == NavigationNodeKind.GROUND && node.position().equals(position))
                                return new CompiledPathNetwork.Point(new UUID(0, 0), position, new NavigationNodeRef(page, shard, node.id()));
                        }
                        if (offset < lease.nodeCount()) return null;
                        if (!lease.mayHaveMoreNodes()) { witnessExhausted = true; return null; }
                        shard++;
                        offset = 0;
                    }
                }
            }
        }
        return null;
    }

    private PathJourneyPlanner.Result witnessPending() throws IOException {
        if (waitingWitness != null) return await(Set.of(waitingWitness));
        return witnessExhausted ? finish(null) : new PathJourneyPlanner.Result.Incomplete();
    }

    private PathJourneyPlanner.Result await(Set<Key> pages) throws IOException {
        return waits++ < MAX_PAGE_WAITS ? new PathJourneyPlanner.Result.AwaitingPhysical(pages) : finish(null);
    }

    private PathJourneyPlanner.Result finish(Replacement result) throws IOException {
        close();
        active = false;
        replacement = result;
        blocked = null;
        return null;
    }

    long retainedUnits() {
        if (search != null) return search.retainedUnits();
        return replacement == null ? 1 : replacement.route().waypoints().size() + (long) replacement.route().segments().size();
    }

    @Override public void close() throws IOException {
        if (search == null) return;
        search.close();
        search = null;
    }
}
