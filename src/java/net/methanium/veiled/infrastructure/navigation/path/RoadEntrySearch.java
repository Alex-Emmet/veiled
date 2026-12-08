package net.methanium.veiled.infrastructure.navigation.path;

import java.io.IOException;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Set;
import net.methanium.veiled.spatial.navigation.path.RoadAssetKey;
import net.methanium.veiled.infrastructure.navigation.page.NavigationGraphAccess;
import net.methanium.veiled.infrastructure.navigation.page.NavigationPagePending;

final class RoadEntrySearch {
    private static final int CANDIDATE_LIMIT = 128;
    record Candidate(GuidedEntryJoin join, RoadIndex.Descriptor road) {
        ForwardRoadQuery.InteriorEntry continuation() {
            return new ForwardRoadQuery.InteriorEntry(road.toId(), PathPassage.paged(road), join.attachment());
        }
    }

    private final PathGraphAccess assets;
    private final NavigationGraphAccess.Sharded graph;
    private final PathSearchContext context;
    private final RoadDependencies dependencies;
    private final Map<Long, Candidate> candidates = new LinkedHashMap<>();
    private long ordinal;
    private int offset, examined;

    RoadEntrySearch(GuidanceJourney.Proof proof, PathSearchContext context) {
        assets = proof.assets();
        graph = proof.graph();
        this.context = context;
        dependencies = new RoadDependencies(assets, context.blocked());
    }

    Map<Long, Candidate> candidates() { return candidates; }
    int retainedUnits() { return 1 + candidates.size() * 8; }

    PathJourneyPlanner.Result scan(PathWork work) throws IOException {
        while (work.available()) {
            var key = new RoadAssetKey.EntryOrigin(context.origin(), ordinal);
            try (var lease = RoadPages.acquire(assets, key, work.checkpoint())) {
                if (lease == null) return awaiting(key);
                if (lease.value() instanceof RoadIndex.Absent && ordinal == 0) return null;
                if (!(lease.value() instanceof RoadIndex.EntryOrigin page)) throw new IOException("Invalid entry origin page");
                while (offset < page.bindings().size() && work.available()) {
                    if (examined == CANDIDATE_LIMIT) return new PathJourneyPlanner.Result.ResourceUnavailable();
                    int before = work.remaining();
                    var pending = load(new RoadAssetKey.EntryJoin(page.bindings().get(offset)), work);
                    if (pending != null) return pending;
                    offset++;
                    examined++;
                    if (work.remaining() == before) work.spend(1);
                }
                if (offset < page.bindings().size()) return new PathJourneyPlanner.Result.Incomplete();
                if (!page.more()) return null;
                ordinal++;
                offset = 0;
            }
        }
        return new PathJourneyPlanner.Result.Incomplete();
    }

    private PathJourneyPlanner.Result load(RoadAssetKey.EntryJoin key, PathWork work) throws IOException {
        var checkpoint = work.checkpoint();
        try (var lease = RoadPages.acquire(assets, key, checkpoint)) {
            if (lease == null) return awaiting(key);
            if (!(lease.value() instanceof RoadIndex.EntryJoin proof) || !proof.origin().equals(context.origin()))
                throw new IOException("Entry proof disagrees with its indexed origin");
            var point = new RoadAssetKey.Point(proof.point());
            try (var marker = RoadPages.acquire(assets, point, checkpoint)) {
                if (marker == null) return awaiting(point);
                if (!(marker.value() instanceof RoadIndex.Point arrival)) throw new IOException("Missing entry join marker");
                var outgoing = new RoadAssetKey.Outgoing(proof.point(), proof.outgoingPage());
                try (var routes = RoadPages.acquire(assets, outgoing, checkpoint)) {
                    if (routes == null) return awaiting(outgoing);
                    if (!(routes.value() instanceof RoadIndex.Outgoing page)) throw new IOException("Missing entry outgoing page");
                    var road = page.routes().stream().filter(route -> route.id() == proof.passage()).findFirst()
                        .orElseThrow(() -> new IOException("Missing bound entry road"));
                    return verify(key, proof, arrival, road, work);
                }
            }
        } catch (NavigationPagePending pending) {
            return new PathJourneyPlanner.Result.AwaitingPhysical(Set.of(pending.key()));
        } catch (IllegalArgumentException malformed) {
            throw new IOException("Invalid compiled entry connector", malformed);
        }
    }

    private PathJourneyPlanner.Result verify(RoadAssetKey.EntryJoin key, RoadIndex.EntryJoin proof, RoadIndex.Point marker,
            RoadIndex.Descriptor road, PathWork work) throws IOException {
        var arc = GuidedPhysicalArc.resolve(graph, proof.witness(), work.checkpoint());
        var join = new GuidedEntryJoin(key, proof, marker, arc);
        if (!road.fromId().equals(marker.point().id()) || !road.from().equals(marker.point().position()))
            throw new IOException("Bound road does not start at the entry join");
        var motion = arc.geometry();
        if (!context.allows(proof.origin(), motion.motion().ends(), motion.portals())) return null;
        switch (dependencies.check(road, work)) {
            case MISSING -> { return awaiting(dependencies.awaiting()); }
            case INCOMPLETE -> { return new PathJourneyPlanner.Result.Incomplete(); }
            case BLOCKED -> { return null; }
            case ALLOWED -> {}
        }
        var existing = candidates.get(road.id());
        if (existing == null || existing.join().physical().geometry().cost() > motion.cost())
            candidates.put(road.id(), new Candidate(join, road));
        return null;
    }

    private static PathJourneyPlanner.Result awaiting(RoadAssetKey key) {
        return new PathJourneyPlanner.Result.AwaitingPaths(Set.of(key));
    }
}
