package net.methanium.veiled.infrastructure.navigation.path;

import java.io.IOException;
import net.methanium.veiled.infrastructure.navigation.path.RoadSearchStore.RoadLabel;
import net.methanium.veiled.infrastructure.navigation.path.RoadSearchStore.RoadVisit;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import net.methanium.veiled.map.navigation.DestinationKey;
import net.minecraft.core.BlockPos;

final class ForwardRoadQuery implements AutoCloseable {
    enum Step { FOUND, UNREACHABLE, MISSING, INCOMPLETE }
    record Candidate(LocalConnectorSearch.Attachment entry, JourneyPassages itinerary, double cost, long terminal) {}
    record InteriorEntry(UUID exit, PathPassage suffix) {}

    private record Goal(UUID point, AttachmentScore score, PathPassage terminal) {}

    private final PathCatalogue catalogue;
    private final PathGraphAccess assets;
    private final DestinationKey destination;
    private final RoadDependencies dependencies;
    private List<LocalConnectorSearch.Attachment> entries;
    private List<InteriorEntry> interiors;
    private final Set<PathPassage.Id> rejected;
    private final RoadSearchStore store;
    private JourneyPassages passages = new JourneyPassages();
    private RoadVisit expanding;
    private RoadAssetKey awaiting;
    private boolean approachChecked;
    private long outgoingPage;
    private Goal goal;
    private UUID reconstruct;
    private Candidate candidate;
    private int seedOffset, edgeOffset;
    private int interiorOffset;

    ForwardRoadQuery(PathCatalogue catalogue, DestinationKey destination, List<LocalConnectorSearch.Attachment> entries,
            Set<PathPassage.Id> rejected, int labelLimit, int queueLimit) {
        this(catalogue, null, destination, entries, rejected, Set.of(), labelLimit, queueLimit);
    }

    ForwardRoadQuery(PathCatalogue catalogue, PathGraphAccess assets, DestinationKey destination,
            List<LocalConnectorSearch.Attachment> entries, Set<PathPassage.Id> rejected, Set<BlockPos> blocked,
            int labelLimit, int queueLimit) {
        this(catalogue, assets, destination, entries, List.of(), rejected, blocked, labelLimit, queueLimit);
    }

    ForwardRoadQuery(PathCatalogue catalogue, PathGraphAccess assets, DestinationKey destination,
            List<LocalConnectorSearch.Attachment> entries, List<InteriorEntry> interiors, Set<PathPassage.Id> rejected,
            Set<BlockPos> blocked, int labelLimit, int queueLimit) {
        this.catalogue = catalogue;
        this.assets = assets;
        dependencies = catalogue == null ? new RoadDependencies(assets, blocked) : null;
        this.destination = destination;
        this.entries = entries;
        this.interiors = interiors;
        this.rejected = rejected;
        store = new RoadSearchStore(labelLimit, queueLimit);
    }

    Step advance(PathWork work) throws IOException {
        if (candidate != null) return Step.FOUND;
        awaiting = null;
        if (reconstruct == null) {
            while (seedOffset < entries.size() && work.take()) {
                var entry = entries.get(seedOffset);
                UUID point = entry.point().id();
                store.improve(point, new RoadLabel(new AttachmentScore(entry.cost(), entry.cost(), point), entry, null, null, 0));
                seedOffset++;
            }
            if (seedOffset < entries.size()) return Step.INCOMPLETE;
            while (interiorOffset < interiors.size() && work.take()) {
                var entry = interiors.get(interiorOffset);
                var score = new AttachmentScore(entry.suffix().cost(), 0, entry.exit());
                store.improve(entry.exit(), new RoadLabel(score, null, null, entry.suffix(), 0));
                interiorOffset++;
            }
            if (interiorOffset < interiors.size()) return Step.INCOMPLETE;
        }

        while (reconstruct == null && work.available()) {
            if (expanding == null) {
                work.take();
                var next = store.pollBest();
                if (next == null || goal != null && next.label().score().compareTo(goal.score()) > 0) {
                    if (goal == null) return Step.UNREACHABLE;
                    reconstruct = goal.point();
                    passages.append(goal.terminal());
                    entries = null;
                    interiors = null;
                    break;
                }
                if (next.generation() != next.label().generation()) continue;
                expanding = next;
                approachChecked = false;
                outgoingPage = 0;
                edgeOffset = 0;
                if (catalogue != null) {
                    var terminal = catalogue.terminal(expanding.point(), destination);
                    if (terminal != null) {
                        var improved = improveGoal(PathPassage.terminal(catalogue, terminal));
                        if (improved != null) goal = improved;
                    }
                }
            } else if (catalogue != null) {
                work.take();
                var outgoing = catalogue.outgoing(expanding.point());
                if (edgeOffset == outgoing.size()) {
                    expanding = null;
                    continue;
                }
                int id = outgoing.get(edgeOffset);
                var arc = catalogue.connections().get(id);
                var passage = PathPassage.connection(catalogue, id);
                var score = score(arc.toId(), passage);
                if (score != null) relax(arc.toId(), passage, score);
                edgeOffset++;
            } else {
                var result = advancePagedExpansion(work);
                if (result != null) return result;
            }
        }
        while (reconstruct != null && work.take()) {
            var label = store.label(reconstruct);
            if (label.previous() == null) {
                if (label.connection() != null) passages.append(label.connection());
                candidate = new Candidate(label.entry(), passages, goal.score().totalCost(), goal.terminal().index());
                goal = null;
                return Step.FOUND;
            }
            passages.append(label.connection());
            reconstruct = label.previous();
        }
        return Step.INCOMPLETE;
    }

    private Step advancePagedExpansion(PathWork work) throws IOException {
        var point = expanding.point();
        if (!approachChecked) {
            var key = new RoadAssetKey.Approach(point, destination);
            try (var lease = RoadPages.acquire(assets, key)) {
                if (lease == null) return await(key);
                switch (lease.value()) {
                    case RoadIndex.Absent ignored -> work.take();
                    case RoadIndex.Approach(var route) -> {
                        if (!point.equals(route.fromId()) || !destination.equals(route.destination()))
                            throw new IOException("Road approach does not match its key");
                        var passage = PathPassage.paged(route);
                        int before = work.remaining();
                        var improved = improveGoal(passage);
                        if (improved != null) {
                            var status = dependencies.check(route, work);
                            var pending = pendingDependencies(status);
                            if (pending != null) return pending;
                            if (status == PathPassage.Availability.ALLOWED) goal = improved;
                        }
                        if (work.remaining() == before) work.take();
                    }
                    default -> throw new IOException("Invalid road approach page");
                }
                approachChecked = true;
            }
            return null;
        }

        var key = new RoadAssetKey.Outgoing(point, outgoingPage);
        try (var lease = RoadPages.acquire(assets, key)) {
            if (lease == null) return await(key);
            if (lease.value() instanceof RoadIndex.Absent && outgoingPage == 0) {
                work.take();
                expanding = null;
                return null;
            }
            if (!(lease.value() instanceof RoadIndex.Outgoing(var routes, var more)) || routes.isEmpty()
                    || routes.size() > RoadIndex.RECORDS_PER_PAGE
                    || more && routes.size() != RoadIndex.RECORDS_PER_PAGE)
                throw new IOException("Invalid outgoing road page: " + key);

            while (edgeOffset < routes.size() && work.available()) {
                var arc = routes.get(edgeOffset);
                if (!point.equals(arc.fromId()) || arc.destination() != null)
                    throw new IOException("Outgoing road does not match its key");
                var passage = PathPassage.paged(arc);
                var score = score(arc.toId(), passage);
                int before = work.remaining();
                if (score != null) {
                    var status = dependencies.check(arc, work);
                    var pending = pendingDependencies(status);
                    if (pending != null) return pending;
                    if (status == PathPassage.Availability.ALLOWED) relax(arc.toId(), passage, score);
                }
                if (work.remaining() == before) work.take();
                edgeOffset++;
            }
            if (edgeOffset < routes.size()) return Step.INCOMPLETE;
            if (more) {
                outgoingPage++;
                edgeOffset = 0;
            } else {
                expanding = null;
            }
        }
        return null;
    }

    private AttachmentScore score(UUID point, PathPassage passage) throws IOException {
        if (rejected.contains(passage.id())) return null;
        var score = extend(expanding.label().score(), passage.cost());
        var old = store.label(point);
        if (goal != null && score.compareTo(goal.score()) > 0 || old != null && score.compareTo(old.score()) >= 0)
            return null;
        return score;
    }

    private void relax(UUID point, PathPassage passage, AttachmentScore score) throws IOException {
        store.improve(point, new RoadLabel(score, expanding.label().entry(), expanding.point(), passage, 0));
    }

    private Goal improveGoal(PathPassage terminal) throws IOException {
        if (rejected.contains(terminal.id())) return null;
        var score = extend(expanding.label().score(), terminal.cost());
        if (goal != null) {
            int comparison = score.compareTo(goal.score());
            if (comparison > 0 || comparison == 0 && terminal.index() >= goal.terminal().index()) return null;
        }
        return new Goal(expanding.point(), score, terminal);
    }

    private Step pendingDependencies(PathPassage.Availability status) {
        return switch (status) {
            case MISSING -> await(dependencies.awaiting());
            case INCOMPLETE -> Step.INCOMPLETE;
            case ALLOWED, BLOCKED -> null;
        };
    }

    private Step await(RoadAssetKey key) {
        awaiting = key;
        return Step.MISSING;
    }

    RoadAssetKey awaiting() { return awaiting; }

    private static AttachmentScore extend(AttachmentScore score, double cost) throws IOException {
        double total = score.totalCost() + cost;
        if (!Double.isFinite(total)) throw new IOException("Road cost overflow");
        return new AttachmentScore(total, score.connectorCost(), score.pointId());
    }

    Candidate candidate() { return candidate; }

    Candidate takeCandidate() throws IOException {
        store.close();
        var result = candidate;
        candidate = null;
        passages = null;
        return result;
    }

    long retainedUnits() {
        return store.retainedUnits();
    }

    @Override public void close() throws IOException {
        try (var storage = store; var output = passages) {
            // Both resources remain owned until the active search worker releases its lease.
        }
    }
}
