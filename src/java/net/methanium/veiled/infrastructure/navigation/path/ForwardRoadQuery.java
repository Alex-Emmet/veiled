package net.methanium.veiled.infrastructure.navigation.path;

import java.io.IOException;
import java.util.Comparator;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.PriorityQueue;
import java.util.Set;
import java.util.UUID;
import net.methanium.veiled.map.navigation.DestinationKey;
import net.minecraft.core.BlockPos;

final class ForwardRoadQuery implements AutoCloseable {
    enum Step { FOUND, UNREACHABLE, MISSING, INCOMPLETE, LIMIT_REACHED }
    record Candidate(LocalConnectorSearch.Attachment entry, JourneyPassages itinerary, double cost, long terminal) {}
    record InteriorEntry(UUID exit, PathPassage suffix) {}

    private record Label(AttachmentScore score, LocalConnectorSearch.Attachment entry, UUID previous, PathPassage connection) {}
    private record Visit(UUID point, Label label) {}
    private record Goal(UUID point, AttachmentScore score, PathPassage terminal) {}

    private final PathCatalogue catalogue;
    private final PathGraphAccess assets;
    private final DestinationKey destination;
    private final RoadDependencies dependencies;
    private List<LocalConnectorSearch.Attachment> entries;
    private List<InteriorEntry> interiors;
    private final Set<PathPassage.Id> rejected;
    private final int labelLimit, queueLimit;
    private Map<UUID, Label> labels = new HashMap<>();
    private PriorityQueue<Visit> queue = new PriorityQueue<>(
        Comparator.comparing((Visit visit) -> visit.label().score()).thenComparing(Visit::point));
    private JourneyPassages passages = new JourneyPassages();
    private Visit expanding;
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
        this.labelLimit = labelLimit;
        this.queueLimit = queueLimit;
    }

    Step advance(PathWork work) throws IOException {
        if (candidate != null) return Step.FOUND;
        awaiting = null;
        if (reconstruct == null) {
            while (seedOffset < entries.size() && work.take()) {
                var entry = entries.get(seedOffset++);
                UUID point = entry.point().id();
                if (!offer(point, new Label(new AttachmentScore(entry.cost(), entry.cost(), point), entry, null, null)))
                    return Step.LIMIT_REACHED;
            }
            if (seedOffset < entries.size()) return Step.INCOMPLETE;
            while (interiorOffset < interiors.size() && work.take()) {
                var entry = interiors.get(interiorOffset++);
                var score = new AttachmentScore(entry.suffix().cost(), 0, entry.exit());
                if (!offer(entry.exit(), new Label(score, null, null, entry.suffix()))) return Step.LIMIT_REACHED;
            }
            if (interiorOffset < interiors.size()) return Step.INCOMPLETE;
        }

        while (reconstruct == null && work.available()) {
            if (expanding == null) {
                work.take();
                var next = queue.poll();
                if (next == null || goal != null && next.label().score().compareTo(goal.score()) > 0) {
                    if (goal == null) return Step.UNREACHABLE;
                    reconstruct = goal.point();
                    passages.append(goal.terminal());
                    queue = null;
                    entries = null;
                    interiors = null;
                    break;
                }
                if (labels.get(next.point()) != next.label()) continue;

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
                int id = outgoing.get(edgeOffset++);
                var arc = catalogue.connections().get(id);
                if (!relax(arc.toId(), PathPassage.connection(catalogue, id))) return Step.LIMIT_REACHED;
            } else {
                var result = advancePagedExpansion(work);
                if (result != null) return result;
            }
        }
        while (reconstruct != null && work.take()) {
            var label = labels.get(reconstruct);
            if (label.previous() == null) {
                if (label.connection() != null) passages.append(label.connection());
                candidate = new Candidate(label.entry(), passages, goal.score().totalCost(), goal.terminal().index());
                labels = null;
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
                    if (status == PathPassage.Availability.ALLOWED && !relax(arc.toId(), passage, score))
                        return Step.LIMIT_REACHED;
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
        var old = labels.get(point);
        if (goal != null && score.compareTo(goal.score()) > 0 || old != null && score.compareTo(old.score()) >= 0)
            return null;
        return score;
    }

    private boolean relax(UUID point, PathPassage passage) throws IOException {
        var score = score(point, passage);
        return score == null || relax(point, passage, score);
    }

    private boolean relax(UUID point, PathPassage passage, AttachmentScore score) {
        return offer(point, new Label(score, expanding.label().entry(), expanding.point(), passage));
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

    private boolean offer(UUID point, Label label) {
        var old = labels.get(point);
        if (old != null && label.score().compareTo(old.score()) >= 0) return true;
        if (old == null && labels.size() == labelLimit || queue.size() == queueLimit) return false;
        labels.put(point, label);
        queue.add(new Visit(point, label));
        return true;
    }

    Candidate candidate() { return candidate; }

    Candidate takeCandidate() {
        var result = candidate;
        candidate = null;
        passages = null;
        return result;
    }

    long retainedUnits() {
        return 1L + (labels == null ? 0 : 2L * labels.size()) + (queue == null ? 0 : queue.size());
    }

    @Override public void close() throws IOException {
        if (passages != null) passages.close();
    }
}
