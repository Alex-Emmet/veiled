package net.methanium.veiled.infrastructure.navigation.path;

import java.io.IOException;
import net.methanium.veiled.spatial.navigation.path.PathAssetKey;
import net.methanium.veiled.spatial.navigation.path.RoadAssetKey;
import net.methanium.veiled.infrastructure.navigation.search.NavigationDeadline;
import java.util.Collections;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import net.methanium.veiled.infrastructure.navigation.path.RoadDestinationCosts.Lookup;
import net.methanium.veiled.infrastructure.navigation.path.RoadSearchStore.RoadLabel;
import net.methanium.veiled.infrastructure.navigation.path.RoadSearchStore.RoadVisit;
import net.methanium.veiled.map.model.position.PositionTarget;
import net.methanium.veiled.map.navigation.DestinationKey;
import net.minecraft.core.BlockPos;
import net.minecraft.world.phys.Vec3;

final class ForwardRoadQuery implements AutoCloseable {
    enum Step { FOUND, UNREACHABLE, MISSING, INCOMPLETE }
    record Candidate(LocalConnectorSearch.Attachment entry, JourneyPassages itinerary, double cost, long terminal) {}
    record InteriorEntry(UUID exit, PathPassage suffix, LocalConnectorSearch.Attachment attachment) {}

    private record Goal(UUID point, AttachmentScore score, PathPassage terminal) {}

    private final PathCatalogue catalogue;
    private final PathGraphAccess assets;
    private final DestinationKey destination;
    private final RoadDestinationCosts costs;
    private final PositionTarget target;
    private final RoadDependencies dependencies;
    private final RoadDetour detour;
    private List<LocalConnectorSearch.Attachment> entries;
    private List<InteriorEntry> interiors;
    private final Set<PathPassage.Id> rejected;
    private final RoadSearchStore store;
    private JourneyPassages passages = new JourneyPassages();
    private RoadVisit expanding;
    private Lookup expandingCost;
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
        this(catalogue, assets, destination, entries, interiors, rejected, blocked, labelLimit, queueLimit, null);
    }

    ForwardRoadQuery(PathCatalogue catalogue, PathGraphAccess assets, DestinationKey destination,
            List<LocalConnectorSearch.Attachment> entries, List<InteriorEntry> interiors, Set<PathPassage.Id> rejected,
            Set<BlockPos> blocked, int labelLimit, int queueLimit, RoadIndex.Destination destinationIndex) {
        this(catalogue, assets, destination, entries, interiors, rejected, blocked, labelLimit, queueLimit, destinationIndex, null);
    }

    ForwardRoadQuery(PathCatalogue catalogue, PathGraphAccess assets, DestinationKey destination,
            List<LocalConnectorSearch.Attachment> entries, List<InteriorEntry> interiors, Set<PathPassage.Id> rejected,
            Set<BlockPos> blocked, int labelLimit, int queueLimit, RoadIndex.Destination destinationIndex, PositionTarget target) {
        this(catalogue, assets, destination, entries, interiors, rejected, blocked, labelLimit, queueLimit,
            RoadDestinationCosts.of(assets, destination, destinationIndex), target, null);
    }

    ForwardRoadQuery(PathCatalogue catalogue, PathGraphAccess assets, DestinationKey destination,
            List<LocalConnectorSearch.Attachment> entries, List<InteriorEntry> interiors, Set<PathPassage.Id> rejected,
            Set<BlockPos> blocked, int labelLimit, int queueLimit, RoadDestinationCosts costs, PositionTarget target,
            RoadDetour detour) {
        this.catalogue = catalogue;
        this.assets = assets;
        // The legacy planner validates selected geometry before publishing it.
        dependencies = catalogue == null && (detour == null || !blocked.isEmpty()) ? new RoadDependencies(assets, blocked) : null;
        this.destination = destination;
        this.costs = costs;
        this.target = catalogue == null ? target : null;
        this.entries = entries;
        this.interiors = interiors;
        this.rejected = rejected;
        this.detour = detour;
        store = new RoadSearchStore(labelLimit, queueLimit);
    }

    Step advance(PathWork work) throws IOException {
        if (candidate != null) return Step.FOUND;
        awaiting = null;
        if (reconstruct == null) {
            while (seedOffset < entries.size() && store.advanceMaintenance(work) && work.take()) {
                var entry = entries.get(seedOffset);
                UUID point = entry.point().id();
                var score = new AttachmentScore(entry.cost(), entry.cost(), point);
                var cost = cost(point, work.checkpoint());
                if (cost instanceof Lookup.Pending(var page)) return await(page);
                double lowerBound = lowerBound(cost, entry.point().position(), score);
                if (Double.isFinite(lowerBound)) {
                    store.improve(point, new RoadLabel(score, entry, null, null, 0, lowerBound, false));
                }
                seedOffset++;
            }
            if (seedOffset < entries.size()) return Step.INCOMPLETE;
            while (interiorOffset < interiors.size() && store.advanceMaintenance(work) && work.take()) {
                var entry = interiors.get(interiorOffset);
                double connector = entry.attachment() == null ? 0 : entry.attachment().cost();
                var score = new AttachmentScore(entry.suffix().cost() + connector, connector, entry.exit());
                var cost = cost(entry.exit(), work.checkpoint());
                if (cost instanceof Lookup.Pending(var page)) return await(page);
                double lowerBound = lowerBound(cost, entry.suffix().to(), score);
                if (Double.isFinite(lowerBound) && !rejected.contains(entry.suffix().id())) {
                    store.improve(entry.exit(), new RoadLabel(score, entry.attachment(), null, entry.suffix(), 0, lowerBound, false));
                }
                interiorOffset++;
            }
            if (interiorOffset < interiors.size()) return Step.INCOMPLETE;
        }

        while (reconstruct == null && work.available()) {
            if (!store.advanceMaintenance(work) || !work.available()) return Step.INCOMPLETE;
            if (expanding == null) {
                work.spend(1);
                var next = store.pollBest();
                if (next != null && next.generation() != next.label().generation()) continue;
                if (next == null || goal != null && pastGoal(next.label())) {
                    if (goal == null) return Step.UNREACHABLE;
                    reconstruct = goal.point();
                    passages.append(goal.terminal());
                    entries = null;
                    interiors = null;
                    break;
                }
                expanding = next;
                expandingCost = null;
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
            } else if (costs.indexed() && expandingCost == null) {
                var cost = costs.lookup(expanding.point(), work.checkpoint());
                if (cost instanceof Lookup.Pending(var page)) return await(page);
                expandingCost = cost;
                approachChecked = cost instanceof Lookup.Known(var hint) && !hint.hasApproach();
            } else if (catalogue != null) {
                work.spend(1);
                var outgoing = catalogue.outgoing(expanding.point());
                if (edgeOffset == outgoing.size()) {
                    expanding = null;
                    continue;
                }
                int id = outgoing.get(edgeOffset);
                var arc = catalogue.connections().get(id);
                var passage = PathPassage.connection(catalogue, id);
                var cost = cost(arc.toId(), work.checkpoint());
                var score = score(arc.toId(), cost, passage);
                if (score != null) relax(arc.toId(), passage, score, cost);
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
            try (var lease = RoadPages.acquire(assets, key, work.checkpoint())) {
                if (lease == null) return await(key);
                switch (lease.value()) {
                    case RoadIndex.Absent ignored -> work.spend(1);
                    case RoadIndex.Approach(var route) -> {
                        if (!point.equals(route.fromId()) || !destination.equals(route.destination()))
                            throw new IOException("Road approach does not match its key");
                        var passage = PathPassage.paged(route);
                        int before = work.remaining();
                        var improved = improveGoal(passage);
                        if (improved != null && dependencies != null) {
                            var status = dependencies.check(route, work);
                            var pending = pendingDependencies(status);
                            if (pending != null) return pending;
                            if (status == PathPassage.Availability.ALLOWED) goal = improved;
                        } else if (improved != null) goal = improved;
                        if (work.remaining() == before) work.spend(1);
                    }
                    default -> throw new IOException("Invalid road approach page");
                }
                approachChecked = true;
            }
            return null;
        }

        var key = new RoadAssetKey.Outgoing(point, outgoingPage);
        try (var lease = RoadPages.acquire(assets, key, work.checkpoint())) {
            if (lease == null) return await(key);
            if (lease.value() instanceof RoadIndex.Absent && outgoingPage == 0) {
                work.spend(1);
                expanding = null;
                return null;
            }
            if (!(lease.value() instanceof RoadIndex.Outgoing(var routes, var more)) || routes.isEmpty()
                    || routes.size() > RoadIndex.RECORDS_PER_PAGE
                    || more && routes.size() != RoadIndex.RECORDS_PER_PAGE)
                throw new IOException("Invalid outgoing road page: " + key);

            while (edgeOffset < routes.size() && !store.maintenancePending() && work.available()) {
                var arc = routes.get(edgeOffset);
                if (!point.equals(arc.fromId()) || arc.destination() != null)
                    throw new IOException("Outgoing road does not match its key");
                var passage = PathPassage.paged(arc);
                var replacement = detour == null ? null : detour.replacement();
                boolean bypassed = replacement != null && replacement.replaces(passage);
                if (bypassed) passage = passage.withCost(replacement.cost());
                var cost = cost(arc.toId(), work.checkpoint());
                if (cost instanceof Lookup.Pending(var page)) return await(page);
                var score = score(arc.toId(), cost, passage);
                int before = work.remaining();
                if (score != null) {
                    var status = bypassed || dependencies == null ? PathPassage.Availability.ALLOWED : dependencies.check(arc, work);
                    var pending = pendingDependencies(status);
                    if (pending != null) return pending;
                    if (status == PathPassage.Availability.ALLOWED) relax(arc.toId(), passage, score, cost);
                    else if (detour != null) detour.consider(passage);
                }
                if (work.remaining() == before) work.spend(1);
                edgeOffset++;
            }
            if (edgeOffset < routes.size()) return store.maintenancePending() ? null : Step.INCOMPLETE;
            if (more) {
                outgoingPage++;
                edgeOffset = 0;
            } else {
                expanding = null;
            }
        }
        return null;
    }

    private AttachmentScore score(UUID point, Lookup cost, PathPassage passage) throws IOException {
        if (rejected.contains(passage.id())
                && (detour == null || detour.replacement() == null || !detour.replacement().replaces(passage))) return null;
        var score = extend(expanding.label().score(), passage.cost());
        double lowerBound = lowerBound(cost, passage.to(), score);
        if (!Double.isFinite(lowerBound) || goal != null && lowerBound > goal.score().totalCost()) return null;
        var old = store.label(point);
        if (goal != null && score.compareTo(goal.score()) > 0 || old != null && score.compareTo(old.score()) >= 0)
            return null;
        return score;
    }

    private void relax(UUID point, PathPassage passage, AttachmentScore score, Lookup cost) throws IOException {
        boolean preferred = expandingCost instanceof Lookup.Known(var hint) && hint.nextPassage() == passage.index();
        store.improve(point, new RoadLabel(score, expanding.label().entry(), expanding.point(), passage, 0,
            lowerBound(cost, passage.to(), score), preferred));
    }

    private boolean pastGoal(RoadLabel label) {
        return !costs.indexed() && target == null ? label.score().compareTo(goal.score()) > 0
            : label.lowerBound() > goal.score().totalCost();
    }

    private Lookup cost(UUID point, Runnable checkpoint) throws IOException {
        return costs.lookup(point, checkpoint);
    }

    private double lowerBound(Lookup remaining, Vec3 position, AttachmentScore score) {
        double cost = score.totalCost();
        if (remaining instanceof Lookup.Unknown) {
            if (target == null) return cost;
            return cost + RoutedCostChecks.distanceLowerBound(target.distanceTo(position.x, position.y, position.z), cost);
        }
        if (!(remaining instanceof Lookup.Known(var hint))) return Double.POSITIVE_INFINITY;

        return cost + RoutedCostChecks.reverseLowerBound(hint.cost(), cost, costs.records());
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

    Set<PathAssetKey> requestedPages() throws IOException {
        return requestedPages(NavigationDeadline.countOnly().checkpoint());
    }

    Set<PathAssetKey> requestedPages(Runnable checkpoint) throws IOException {
        if (awaiting instanceof RoadAssetKey.Dependencies) return dependencies.requestedPages(checkpoint);
        if (!(awaiting instanceof RoadAssetKey.Approach || awaiting instanceof RoadAssetKey.Outgoing || awaiting instanceof RoadAssetKey.Policy))
            return Set.of(awaiting);

        var pages = new LinkedHashSet<PathAssetKey>();
        pages.add(awaiting);
        if (!costs.indexed()) {
            if (awaiting instanceof RoadAssetKey.Approach(var point, var ignored))
                RoadPages.requestIfMissing(assets, pages, new RoadAssetKey.Outgoing(point, 0), checkpoint);
            var next = store.nextResidentPoint();
            if (next != null) {
                RoadPages.requestIfMissing(assets, pages, new RoadAssetKey.Approach(next, destination), checkpoint);
                RoadPages.requestIfMissing(assets, pages, new RoadAssetKey.Outgoing(next, 0), checkpoint);
            }
        } else if (expanding != null) {
            costs.lookahead(expanding.point(), pages, RoadPages.REQUEST_BATCH_SIZE, checkpoint);
        } else {
            // Seeds wait on independent policy records, so request the next few together.
            for (int i = seedOffset; i < entries.size() && pages.size() < RoadPages.REQUEST_BATCH_SIZE; i++)
                requestCost(entries.get(i).point().id(), pages, checkpoint);
            for (int i = interiorOffset; i < interiors.size() && pages.size() < RoadPages.REQUEST_BATCH_SIZE; i++)
                requestCost(interiors.get(i).exit(), pages, checkpoint);
        }
        return Collections.unmodifiableSet(pages);
    }

    private void requestCost(UUID point, Set<PathAssetKey> pages, Runnable checkpoint) throws IOException {
        if (costs.lookup(point, checkpoint) instanceof Lookup.Pending(var page)) pages.add(page);
    }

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
