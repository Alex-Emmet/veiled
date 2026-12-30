package net.methanium.veiled.infrastructure.navigation.path;

import java.io.IOException;
import java.util.ArrayList;
import java.util.Objects;
import java.util.Set;
import net.methanium.veiled.spatial.navigation.path.PathAssetKey;
import net.methanium.veiled.spatial.navigation.path.RoadAssetKey;
import net.methanium.veiled.infrastructure.navigation.page.NavigationArtifactIdentity;
import net.methanium.veiled.infrastructure.navigation.page.NavigationGraphAccess;
import net.methanium.veiled.infrastructure.navigation.page.NavigationPagePending;
import net.methanium.veiled.infrastructure.navigation.page.PagedNavigationFile;
import net.methanium.veiled.spatial.navigation.page.ShardedNavigationPage;
import net.methanium.veiled.spatial.navigation.NavigationRoute;
import net.methanium.veiled.infrastructure.navigation.search.RouteWindow;
import net.methanium.veiled.infrastructure.navigation.search.RouteWindowBuilder;
import net.methanium.veiled.spatial.navigation.format.InvalidNavigationArtifactException;
import net.methanium.veiled.map.model.position.PositionTarget;
import net.minecraft.world.phys.Vec3;

public final class GuidanceJourney {
    public sealed interface JourneyWindow permits GuidedRouteWindow, JourneyWindow.Unproven {
        RouteWindow geometry();

        default boolean admits(boolean strict, NavigationArtifactIdentity artifact, JourneyWindow previous) {
            if (this instanceof GuidedRouteWindow guided) {
                return strict && guided.artifact().equals(artifact)
                    && (previous == null || previous instanceof GuidedRouteWindow current && guided.continues(current));
            }
            return !strict;
        }

        record Unproven(RouteWindow geometry) implements JourneyWindow {
            public Unproven {
                Objects.requireNonNull(geometry);
            }
        }
    }

    private static final double STRAIGHT_ROAD_COSINE = Math.cos(Math.toRadians(5));

    private final NavigationRoute entry;
    private final JourneyPassages passages;
    private final RoadDetour.Replacement detour;
    private final Proof proof;
    private final GuidedEntryJoin entryJoin;
    private int entryEdge, piece, pointOffset, detourEdge;
    private long passageIndex, chunk = -1;
    private RouteWindow preceding;
    private GuidedRouteWindow precedingGuidance;
    private long nextGateOrdinal;
    private PassageOrigin terminal;
    private GuidedPhysicalArc physical;
    private RoadIndex.DirectedCorridor corridor;
    private RouteGuarantee guarantee = RouteGuarantee.FULLY_VALIDATED;
    private long boundary = -1;
    // The last kept bend, so a road that curves gently still gains bends.
    private Vec3 roadFrom;

    record Proof(NavigationArtifactIdentity artifact, long itineraryRevision, PathGraphAccess assets, NavigationGraphAccess.Sharded graph,
            PositionTarget target) {
        Proof {
            Objects.requireNonNull(assets);
            Objects.requireNonNull(target);
            if (!PagedNavigationFile.nodeGateProofs(artifact.formatVersion()) || itineraryRevision < 0
                    || !artifact.equals(graph.identity()))
                throw new IllegalArgumentException("Invalid journey proof owner");
        }
    }

    GuidanceJourney(NavigationRoute entry, JourneyPassages passages) {
        this(entry, passages, null);
    }

    GuidanceJourney(NavigationRoute entry, JourneyPassages passages, RoadDetour.Replacement detour) {
        this(entry, passages, detour, null);
    }

    GuidanceJourney(NavigationRoute entry, JourneyPassages passages, RoadDetour.Replacement detour, Proof proof) {
        this(entry, passages, detour, proof, null);
    }

    GuidanceJourney(NavigationRoute entry, JourneyPassages passages, RoadDetour.Replacement detour, Proof proof,
            GuidedEntryJoin entryJoin) {
        if (proof != null && (detour != null || entryJoin == null && !entry.segments().isEmpty())
                || entryJoin != null && (proof == null || !entryJoin.route().equals(entry)))
            throw new IllegalArgumentException("Uncertified geometry cannot begin a proven journey");
        this.entry = entry;
        this.passages = passages;
        this.detour = detour;
        this.proof = proof;
        this.entryJoin = entryJoin;
        roadFrom = entry.waypoints().getFirst();
    }

    // A prefix-validated journey grows as its itinerary is extended and never ends a window before the destination.
    void guarantee(RouteGuarantee guarantee) { this.guarantee = guarantee; }

    // Ends guidance at a validated boundary after its continuation failed; later windows stop there instead of waiting.
    void stopAt(long validatedSegments) {
        long end = Math.addExact(entry.segments().size(), validatedSegments);
        long publishedEnd = preceding == null ? 0 : Math.addExact(preceding.startSegment(), preceding.route().segments().size());
        if (validatedSegments < 0 || end < publishedEnd || boundary >= 0 && end != boundary)
            throw new IllegalArgumentException("Invalid validated guidance boundary");
        boundary = end;
    }

    long retainedUnits() {
        return entry.waypoints().size() + entry.segments().size() + 1L
            + (precedingGuidance == null ? 0 : GuidedRouteWindow.retainedUnits(precedingGuidance.spans(), precedingGuidance.nodeGates()));
    }

    WindowBuilder guidedWindow(GuidedRouteWindow previous) {
        if (proof == null || previous != precedingGuidance)
            throw new IllegalArgumentException("Stale proven journey window");
        return new WindowBuilder(previous == null ? null : previous.geometry(), true);
    }

    final class WindowBuilder {
        private final RouteWindowBuilder display;
        private final ArrayList<GuidanceSpan> spans;
        private final ArrayList<NodeGateOccurrence> gates;
        private PathPassage passage;
        private Set<PathAssetKey> awaiting;
        private ShardedNavigationPage.Key awaitingPhysical;
        private boolean awaitingPassages;
        private boolean stopped;
        private final long previousEnd;

        WindowBuilder(RouteWindow previous) {
            this(previous, false);
        }

        private WindowBuilder(RouteWindow previous, boolean guided) {
            if (previous != preceding || guided != (proof != null))
                throw new IllegalArgumentException("Stale or mismatched journey window");
            display = new RouteWindowBuilder(entry.waypoints().getFirst(), previous);
            previousEnd = display.nextSegment();
            spans = guided ? new ArrayList<>() : null;
            gates = guided ? new ArrayList<>() : null;
            if (guided && precedingGuidance != null) {
                long start = display.startSegment();
                var previousSpans = precedingGuidance.spans();
                int offset = Math.toIntExact(start - precedingGuidance.geometry().startSegment());
                spans.addAll(previousSpans.subList(offset, previousSpans.size()));
                for (var gate : precedingGuidance.nodeGates()) {
                    if (gate.sourceExitSegment() > start) gates.add(gate);
                }
            }
        }

        Set<PathAssetKey> awaiting() { return awaiting; }
        ShardedNavigationPage.Key awaitingPhysical() { return awaitingPhysical; }
        // The window reached the end of a validated prefix before filling, so the itinerary must be extended first.
        boolean awaitingPassages() { return awaitingPassages; }
        // Earlier windows already reach the validated boundary, so guidance has nothing more to publish.
        boolean stopped() { return stopped; }
        long retainedUnits() {
            return display.retainedUnits() + (spans == null ? 0 : GuidedRouteWindow.retainedUnits(spans, gates))
                + (corridor == null ? 0 : corridor.retainedUnits());
        }

        RouteWindow advance(PathGraphAccess assets, PathWork work) throws IOException {
            if (proof != null) throw new IllegalStateException("Proven journey requires typed window publication");
            return build(assets, work);
        }

        GuidedRouteWindow advanceGuided(PathWork work) throws IOException {
            if (proof == null) throw new IllegalStateException("Missing journey proof owner");
            var geometry = build(proof.assets(), work);
            return geometry == null ? null : precedingGuidance;
        }

        private RouteWindow build(PathGraphAccess assets, PathWork work) throws IOException {
            awaiting = null;
            awaitingPhysical = null;
            awaitingPassages = false;
            boolean complete = guarantee == RouteGuarantee.FULLY_VALIDATED;
            while (entryEdge < entry.segments().size() && !display.full() && work.take()) {
                if (entryJoin != null) spans.add(new GuidanceSpan(display.nextSegment(), -1, null, 0, entryEdge,
                    null, entryJoin.physical(), null, entryJoin));
                display.append(entry.waypoints().get(entryEdge + 1), entry.segments().get(entryEdge++));
            }
            while (entryEdge == entry.segments().size() && passageIndex < passages.size() && display.nextSegment() != boundary) {
                if (passage == null) {
                    if (!work.take()) break;
                    passage = passages.get(passageIndex);
                    if (proof != null && (!passage.paged() || passage.origin() == null
                            || passage.firstPiece() != 0 && (passageIndex != 0 || passage.terminal())
                            || passage.origin().passage() != passage.index()
                            || passage.terminal() != (passage.origin().destination() != null)
                            || passage.terminal() != (complete && passageIndex + 1 == passages.size())))
                        throw invalid("Missing proof origin or uncertified passage attachment");
                    if (chunk == -1) {
                        chunk = passage.firstChunk();
                        piece = passage.firstOffset();
                        if (proof == null) {
                            boolean bend = turns(roadFrom, passage.from(), passage.to());
                            if (bend) display.bendRoad();
                            if (bend || passageIndex == 0) roadFrom = passage.from();
                        }
                    }
                }
                if (detour != null && detour.replaces(passage)) {
                    var route = detour.route();
                    if (!display.end().equals(route.waypoints().get(detourEdge)))
                        throw new IOException("Discontinuous road detour");
                    while (detourEdge < route.segments().size() && !display.full() && work.take()) {
                        display.append(route.waypoints().get(detourEdge + 1), route.segments().get(detourEdge));
                        detourEdge++;
                    }
                    if (detourEdge < route.segments().size()) return display.full() ? finish(false) : null;

                    detourEdge = 0;
                    finishPassage();
                    continue;
                }
                if (chunk == passage.chunks()) {
                    if (!work.take()) break;
                    finishPassage();
                    continue;
                }
                if (display.full()) return finish(false);
                if (!work.available()) return null;
                if (proof != null && passage.firstPiece() > 0 && chunk > 0 && corridor == null) {
                    try (var certified = passage.acquireRoad(assets, 0, work.checkpoint())) {
                        if (certified == null) {
                            awaiting = Set.of(passage.key(0));
                            return null;
                        }
                        readCorridor(certified.value().corridor());
                    }
                }
                try (var certified = proof == null ? null : passage.acquireRoad(assets, chunk, work.checkpoint());
                     var legacy = proof == null ? passage.acquire(assets, chunk, work.checkpoint()) : null) {
                    if (certified == null && legacy == null) {
                        awaiting = passages.requestedGeometry(assets, passageIndex, chunk, work.checkpoint());
                        return null;
                    }
                    var pieces = certified == null ? legacy.value() : certified.value().pieces();
                    if (certified != null && certified.value().corridorWitnesses().isEmpty())
                        throw invalid("Missing ordered corridor proof");
                    if (certified != null && chunk == 0) readCorridor(certified.value().corridor());
                    while (piece < pieces.size()) {
                        var part = pieces.get(piece);
                        var witness = certified == null ? null : certified.value().corridorWitnesses().get(piece);
                        if (witness != null && physical == null) {
                            if (corridor != null && !corridor.covers(witness.transition()))
                                throw invalid("Guidance continuation disagrees with its corridor envelope");
                            if (display.full()) return finish(false);
                            try {
                                physical = GuidedPhysicalArc.resolve(proof.graph(), part, witness, work.checkpoint());
                            } catch (NavigationPagePending pending) {
                                awaitingPhysical = pending.key();
                                return null;
                            }
                        }
                        if (pointOffset == 0 && !display.end().equals(part.from()))
                            throw new IOException("Discontinuous journey passage");
                        while (pointOffset < part.passage().size()) {
                            if (display.full()) return finish(false);
                            if (!work.take()) return null;
                            if (witness != null && !attest(part, witness, work.checkpoint())) return null;
                            display.append(part.passage().get(pointOffset++), part.traversal());
                            if (display.nextSegment() == boundary) return finish(false);
                        }
                        pointOffset = 0;
                        physical = null;
                        piece++;
                    }
                }
                piece = 0;
                chunk++;
            }

            if (display.nextSegment() == boundary) {
                if (boundary > previousEnd) return finish(false);
                stopped = true;
                return null;
            }
            boolean exhausted = entryEdge == entry.segments().size() && passageIndex == passages.size();
            if (exhausted && !complete) {
                if (display.full()) return finish(false);
                awaitingPassages = true;
                return null;
            }
            return exhausted || display.full() && entryEdge < entry.segments().size() ? finish(exhausted) : null;
        }

        private void readCorridor(RoadIndex.DirectedCorridor loaded) throws IOException {
            boolean required = PagedNavigationFile.corridorEnvelopes(proof.artifact().formatVersion());
            if (required != (loaded != null) || loaded != null && (passage.firstPiece() == 0 && !loaded.from().equals(passage.from())
                    || !passage.terminal() && !loaded.to().equals(passage.to()) || corridor != null && !loaded.equals(corridor)))
                throw invalid("Guidance passage differs from its authenticated corridor envelope");
            corridor = loaded;
        }

        private boolean attest(CompiledPathPiece part, RoadIndex.CorridorWitness witness, Runnable checkpoint) throws IOException {
            long sourcePiece = Math.addExact(Math.multiplyExact(chunk, RoadIndex.PIECES_PER_PAGE), piece);
            var span = new GuidanceSpan(display.nextSegment(), passageIndex, passage.origin(), sourcePiece, pointOffset,
                witness, physical, corridor);
            if (!passage.terminal() && sourcePiece == passage.pieces() - 1 && pointOffset + 1 == part.passage().size()) {
                var key = new RoadAssetKey.Point(passage.origin().to());
                try (var lease = RoadPages.acquire(proof.assets(), key, checkpoint)) {
                    if (lease == null) {
                        awaiting = Set.of(key);
                        return false;
                    }
                    if (!(lease.value() instanceof RoadIndex.Point arrival) || arrival.gate() == null
                            || !arrival.point().id().equals(key.id()) || !arrival.point().position().equals(part.to())
                            || !arrival.point().binding().equals(physical.geometry().target()))
                        throw invalid("Proven passage lacks its authenticated node gate");
                    gates.add(new NodeGateOccurrence(proof.itineraryRevision(), nextGateOrdinal, span, arrival));
                }
                nextGateOrdinal = Math.incrementExact(nextGateOrdinal);
            }
            spans.add(span);
            return true;
        }

        private void finishPassage() throws IOException {
            if (proof != null && !display.end().equals(passage.to())) throw invalid("Proven passage endpoint differs from geometry");
            if (proof != null && passage.terminal()) terminal = passage.origin();
            passageIndex++;
            passage = null;
            corridor = null;
            chunk = -1;
        }

        private RouteWindow finish(boolean last) throws IOException {
            var geometry = display.finish(last);
            if (proof != null) {
                try {
                    precedingGuidance = new GuidedRouteWindow(geometry, proof.artifact(), proof.itineraryRevision(), spans, gates,
                        terminal, terminal == null ? null : proof.target(), boundary < 0 ? guarantee : RouteGuarantee.PREFIX_VALIDATED);
                } catch (IllegalArgumentException failure) {
                    throw new InvalidNavigationArtifactException("Invalid directed guidance provenance", failure);
                }
            }
            preceding = geometry;
            return preceding;
        }
    }

    private static boolean turns(Vec3 before, Vec3 point, Vec3 after) {
        var arriving = point.subtract(before).horizontal();
        var leaving = after.subtract(point).horizontal();
        double lengths = arriving.length() * leaving.length();
        return lengths > 0 && arriving.dot(leaving) < STRAIGHT_ROAD_COSINE * lengths;
    }

    private static InvalidNavigationArtifactException invalid(String reason) {
        return new InvalidNavigationArtifactException(reason);
    }
}
