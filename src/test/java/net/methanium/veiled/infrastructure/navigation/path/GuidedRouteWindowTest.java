package net.methanium.veiled.infrastructure.navigation.path;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.IOException;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.stream.IntStream;
import net.methanium.veiled.spatial.navigation.path.RoadAssetKey;
import net.methanium.veiled.spatial.navigation.page.LinearMotion;
import net.methanium.veiled.infrastructure.navigation.geometry.NavigationObstacles;
import net.methanium.veiled.infrastructure.navigation.geometry.NavigationSeedGeometry;
import net.methanium.veiled.spatial.navigation.page.NavigationNode;
import net.methanium.veiled.spatial.navigation.TraversalType;
import net.methanium.veiled.infrastructure.navigation.page.NavigationArtifactIdentity;
import net.methanium.veiled.infrastructure.navigation.page.NavigationGraphAccess;
import net.methanium.veiled.spatial.navigation.page.NavigationNodeRef;
import net.methanium.veiled.spatial.navigation.page.NavigationPage;
import net.methanium.veiled.spatial.navigation.page.NavigationPageId;
import net.methanium.veiled.infrastructure.navigation.page.NavigationPageLease;
import net.methanium.veiled.infrastructure.navigation.page.NavigationPageLookup;
import net.methanium.veiled.infrastructure.navigation.page.PagedNavigationFile;
import net.methanium.veiled.infrastructure.navigation.page.PhysicalArcRef;
import net.methanium.veiled.spatial.navigation.page.ShardedNavigationPage;
import net.methanium.veiled.spatial.navigation.NavigationRoute;
import net.methanium.veiled.infrastructure.navigation.search.RouteWindow;
import net.methanium.veiled.spatial.navigation.format.InvalidNavigationArtifactException;
import net.methanium.veiled.infrastructure.navigation.storage.NavigationAccounting;
import net.methanium.veiled.map.model.position.PositionRegion;
import net.methanium.veiled.map.navigation.DestinationKey;
import net.methanium.veiled.map.persistence.AuthoredNavigation.Direction;
import net.methanium.veiled.map.persistence.AuthoredNavigation.Envelope;
import net.methanium.veiled.map.persistence.AuthoredNavigation.Traversal;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.Vec3;
import org.junit.jupiter.api.Test;

class GuidedRouteWindowTest {
    private static final UUID FROM = new UUID(0, 1);
    private static final UUID TO = new UUID(0, 2);
    private static final UUID LINK = new UUID(0, 3);
    private static final UUID CORRIDOR = new UUID(0, 4);
    private static final UUID CONTROL = new UUID(0, 5);
    private static final int PIECES = 255;
    private static final int FORMAT = PagedNavigationFile.CORRIDOR_ENVELOPE_FORMAT;
    private static final NavigationArtifactIdentity ARTIFACT =
        new NavigationArtifactIdentity("1".repeat(64), FORMAT, PagedNavigationFile.movement(FORMAT).id());

    @Test
    void preservesProofAcrossOverlapAndOrdersTwoVisitsToTheSameDirectedLink() throws IOException {
        var fixture = forwardRoad();
        var reverse = road(fixture.pages(), fixture.graph(), 1, Direction.REVERSE);
        var assets = fixture.assets();
        try (var passages = new JourneyPassages()) {
            appendItinerary(passages, List.of(fixture.passage(), reverse, fixture.passage()));
            var journey = journey(passages, fixture);

            var first = journey.guidedWindow(null).advanceGuided(new PathWork(1024));
            var second = journey.guidedWindow(first).advanceGuided(new PathWork(1024));
            var third = journey.guidedWindow(second).advanceGuided(new PathWork(1024));
            assertTrue(third.geometry().last());
            assertEquals(252, second.geometry().startSegment());
            assertEquals(first.spans().subList(252, 256), second.spans().subList(0, 4));
            assertEquals(first.nodeGates().getFirst(), second.nodeGates().getFirst());
            assertEquals(0, assets.activeLeases());

            var firstVisit = first.nodeGates().getFirst();
            var reverseVisit = second.nodeGates().getLast();
            var repeatedVisit = third.nodeGates().getLast();
            assertEquals(firstVisit.pointId(), repeatedVisit.pointId());
            assertEquals(new RoadIndex.NodeGate(TO, .25, .125), repeatedVisit.arrival().gate());
            assertEquals(firstVisit.incoming().origin(), repeatedVisit.incoming().origin());
            assertEquals(firstVisit.incoming().witness(), repeatedVisit.incoming().witness());
            assertEquals(first.spans().getFirst().corridor(), repeatedVisit.incoming().corridor());
            assertEquals(Direction.REVERSE, reverseVisit.incoming().corridor().direction());
            assertEquals(new Envelope(.75, 0, 2), repeatedVisit.incoming().corridor().envelope());
            assertEquals(0, firstVisit.incoming().fromSection());
            assertEquals(1, firstVisit.incoming().toSection());
            assertEquals(0, firstVisit.incoming().firstMicrosegment());
            assertEquals(3, firstVisit.incoming().endMicrosegment());
            assertEquals(2, firstVisit.incoming().witness().transition().crossings().getFirst().segment());
            assertEquals(2, repeatedVisit.incoming().occurrence());

            var frontier = new AuthoredJourneyCursor(first, 9, 0, pose(0), 4);
            assertFalse(frontier.install(third));
            frontier.observe(9, 1, pose(PIECES));
            assertEquals(AuthoredJourneyCursor.State.WAITING_FOR_WORK, trace(frontier, 2));
            assertEquals(0, frontier.nextGateOrdinal());
            trace(frontier, 512);
            assertEquals(1, frontier.nextGateOrdinal());
            assertTrue(second.continues(first));
            var geometry = second.geometry();
            var shifted = new ArrayList<>(geometry.route().waypoints());
            shifted.set(1, shifted.get(1).add(0, 0, 0.125));
            assertThrows(IllegalArgumentException.class, () -> new GuidedRouteWindow(
                new RouteWindow(new NavigationRoute(shifted, geometry.route().segments()),
                    geometry.startSegment(), geometry.startDistance(), geometry.last()), second.artifact(),
                second.itineraryRevision(), second.spans(), second.nodeGates(), second.terminal(), second.terminalTarget(),
                second.guarantee()));
            var wrongDistance = new GuidedRouteWindow(new RouteWindow(geometry.route(), geometry.startSegment(),
                geometry.startDistance() + 1, geometry.last()), second.artifact(),
                second.itineraryRevision(), second.spans(), second.nodeGates(), second.terminal(), second.terminalTarget(),
                second.guarantee());
            assertFalse(wrongDistance.continues(first));
            assertFalse(frontier.install(wrongDistance));
            assertEquals(1, frontier.nextGateOrdinal());
            assertTrue(frontier.install(second));
            frontier.observe(9, 2, pose(0));
            trace(frontier, 512);
            assertEquals(2, frontier.nextGateOrdinal());
            frontier.observe(9, 3, pose(PIECES));
            assertEquals(AuthoredJourneyCursor.State.WAITING_FOR_WINDOW, trace(frontier, 512));
            assertEquals(2, frontier.nextGateOrdinal());
            assertTrue(frontier.install(third));
            trace(frontier, 512);
            assertEquals(3, frontier.nextGateOrdinal());
        }
    }

    @Test
    void aValidatedPrefixPublishesProvisionalWindowsUntilItsItineraryIsComplete() throws IOException {
        var fixture = forwardRoad();
        var reverse = road(fixture.pages(), fixture.graph(), 1, Direction.REVERSE);
        try (var passages = new JourneyPassages(false)) {
            passages.append(fixture.passage());
            passages.append(reverse);
            var journey = journey(passages, fixture);
            journey.guarantee(RouteGuarantee.PREFIX_VALIDATED);

            var first = journey.guidedWindow(null).advanceGuided(new PathWork(1024));
            assertEquals(RouteGuarantee.PREFIX_VALIDATED, first.guarantee());
            assertFalse(first.geometry().last());
            assertNull(first.terminal());

            // The continuation stops at the prefix boundary instead of ending the route or reaching past it.
            var builder = journey.guidedWindow(first);
            assertNull(builder.advanceGuided(new PathWork(1024)));
            assertTrue(builder.awaitingPassages());

            passages.append(fixture.passage());
            passages.append(terminal());
            journey.guarantee(RouteGuarantee.FULLY_VALIDATED);
            var second = builder.advanceGuided(new PathWork(1024));
            assertEquals(RouteGuarantee.FULLY_VALIDATED, second.guarantee());
            assertTrue(second.continues(first));
            var third = journey.guidedWindow(second).advanceGuided(new PathWork(1024));
            assertTrue(third.geometry().last());
            assertEquals(RouteGuarantee.FULLY_VALIDATED, third.guarantee());
            assertThrows(IllegalArgumentException.class, () -> new GuidedRouteWindow(third.geometry(), third.artifact(),
                third.itineraryRevision(), third.spans(), third.nodeGates(), third.terminal(), third.terminalTarget(),
                RouteGuarantee.PREFIX_VALIDATED));
            assertEquals(0, fixture.assets().activeLeases());
        }
    }

    @Test
    void aStoppedPrefixPublishesItsFinalValidatedSegmentsBehindTheWindowOverlap() throws IOException {
        var fixture = forwardRoad();
        var reverse = road(fixture.pages(), fixture.graph(), 1, Direction.REVERSE);
        try (var passages = new JourneyPassages(false)) {
            passages.append(fixture.passage());
            passages.append(reverse);
            passages.append(fixture.passage());
            var journey = journey(passages, fixture);
            journey.guarantee(RouteGuarantee.PREFIX_VALIDATED);
            var first = journey.guidedWindow(null).advanceGuided(new PathWork(1024));
            var second = journey.guidedWindow(first).advanceGuided(new PathWork(1024));
            assertEquals(508, second.geometry().startSegment() + second.spans().size());

            // No legal continuation exists, so the final window ends exactly where the checked passages end.
            journey.stopAt(514);
            var last = journey.guidedWindow(second).advanceGuided(new PathWork(1024));
            assertTrue(last.continues(second));
            assertFalse(last.geometry().last());
            assertNull(last.terminal());
            assertEquals(RouteGuarantee.PREFIX_VALIDATED, last.guarantee());
            assertEquals(514, last.geometry().startSegment() + last.spans().size());
            assertEquals(position(PIECES), last.geometry().route().waypoints().getLast());
            assertEquals(2, last.spans().getLast().occurrence());

            var after = journey.guidedWindow(last);
            assertNull(after.advanceGuided(new PathWork(1024)));
            assertTrue(after.stopped());
            assertFalse(after.awaitingPassages());
            assertEquals(0, fixture.assets().activeLeases());
        }
    }

    @Test
    void aStoppedPrefixKeepsTheValidatedPartOfAnUnfinishedPassage() throws IOException {
        var fixture = forwardRoad();
        var reverse = road(fixture.pages(), fixture.graph(), 1, Direction.REVERSE);
        try (var passages = new JourneyPassages(false)) {
            passages.append(fixture.passage());
            passages.append(reverse);
            passages.append(fixture.passage());
            var journey = journey(passages, fixture);
            journey.guarantee(RouteGuarantee.PREFIX_VALIDATED);
            var first = journey.guidedWindow(null).advanceGuided(new PathWork(1024));

            // The last reverse step is blocked, leaving two validated segments after the first window.
            journey.stopAt(258);
            var last = journey.guidedWindow(first).advanceGuided(new PathWork(1024));
            assertTrue(last.continues(first));
            assertEquals(258, last.geometry().startSegment() + last.spans().size());
            assertEquals(position(reverseNode(3)), last.geometry().route().waypoints().getLast());
            assertEquals(1, last.nodeGates().size());
            var after = journey.guidedWindow(last);
            assertNull(after.advanceGuided(new PathWork(1024)));
            assertTrue(after.stopped());
            assertThrows(IllegalArgumentException.class, () -> journey.stopAt(259));
            assertThrows(IllegalArgumentException.class, () -> journey.stopAt(257));
        }
    }

    @Test
    void waitsForSupportedObservedArrivalAndDropsPendingMotionAfterCorrection() throws IOException {
        try (var passages = new JourneyPassages()) {
            var frontier = singleRoadCursor(passages, 4);
            arriveWhileGeometryIsPending(frontier);
            assertEquals(0, frontier.nextGateOrdinal());
            frontier.observe(10, 3, pose(PIECES));
            assertEquals(AuthoredJourneyCursor.State.REATTACH, trace(frontier, 512));
            assertEquals(0, frontier.nextGateOrdinal());
        }
    }

    @Test
    void resumesAStationarySupportedArrivalAfterGeometryIsReady() throws IOException {
        try (var passages = new JourneyPassages()) {
            var frontier = singleRoadCursor(passages, 3);
            arriveWhileGeometryIsPending(frontier);
            trace(frontier, 512);
            assertEquals(1, frontier.nextGateOrdinal());
        }
    }

    @Test
    void retriesBlockedMovementWithoutDiscardingTheCurrentGate() throws IOException {
        try (var passages = new JourneyPassages()) {
            var frontier = singleRoadCursor(passages, 3);
            frontier.observe(9, 1, pose(PIECES));
            assertEquals(AuthoredJourneyCursor.State.BLOCKED,
                frontier.advance(512, (from, to, traversal, portals, supported, floor) -> from.equals(to)
                    ? AuthoredJourneyCursor.Verification.PERMITTED : AuthoredJourneyCursor.Verification.BLOCKED));
            assertEquals(0, frontier.nextGateOrdinal());
            assertEquals(AuthoredJourneyCursor.State.COMPLETE, trace(frontier, 512));
            assertEquals(1, frontier.nextGateOrdinal());
        }
    }

    @Test
    void retreatsThroughObservedAdjacentSegmentsWithoutAdvancingTheGate() throws IOException {
        try (var passages = new JourneyPassages()) {
            var frontier = singleRoadCursor(passages, 3);
            frontier.observe(9, 1, pose(5));
            assertEquals(AuthoredJourneyCursor.State.TRACKING, trace(frontier, 32));
            assertEquals(5, frontier.sourceSegment());

            frontier.observe(9, 2, pose(2));
            assertEquals(AuthoredJourneyCursor.State.TRACKING, trace(frontier, 32));
            assertEquals(2, frontier.sourceSegment());
            assertEquals(0, frontier.fraction());
            assertEquals(0, frontier.nextGateOrdinal());
        }
    }

    @Test
    void connectsInsideTheCurrentWalkingSpanWithoutAdvancingItsGate() throws IOException {
        var geometry = new NavigationSeedGeometry(new NavigationObstacles(List.of(new AABB(-16, 0, -16, 16, 1, 16))),
            Set.of(), Set.of(), Set.of(), Set.of(ChunkPos.pack(-1, -1), ChunkPos.pack(0, -1),
                ChunkPos.pack(-1, 0), ChunkPos.pack(0, 0)));
        try (var passages = new JourneyPassages()) {
            var frontier = singleRoadCursor(passages, 3);
            var anchor = position(5).lerp(position(6), .5);
            var feet = anchor.add(0, 0, .125);
            frontier.observe(9, 1, new AuthoredJourneyCursor.Pose(feet, true));
            assertEquals(AuthoredJourneyCursor.State.TRACKING, trace(frontier, 32));
            assertEquals(5, frontier.sourceSegment());

            var passage = frontier.displayConnector(geometry, null, Set.of(), (from, to, traversal, portals, supported, floor) ->
                AuthoredJourneyCursor.Verification.PERMITTED);
            assertFalse(passage.isEmpty());
            assertEquals(anchor, passage.getLast());
            for (var verification : List.of(AuthoredJourneyCursor.Verification.PENDING, AuthoredJourneyCursor.Verification.BLOCKED)) {
                assertTrue(frontier.displayConnector(geometry, null, Set.of(),
                    (from, to, traversal, portals, supported, floor) -> verification).isEmpty());
            }
            assertEquals(feet, frontier.tracedFeet());
            assertEquals(5, frontier.sourceSegment());
            assertEquals(0, frontier.nextGateOrdinal());

            var gateSpan = position(PIECES - 2).lerp(position(PIECES - 1), .5).add(0, 0, .125);
            frontier.observe(9, 2, new AuthoredJourneyCursor.Pose(gateSpan, true));
            assertEquals(AuthoredJourneyCursor.State.TRACKING, trace(frontier, 512));
            assertEquals(PIECES - 2, frontier.sourceSegment());
            assertTrue(frontier.displayConnector(geometry, null, Set.of(), (from, to, traversal, portals, supported, floor) ->
                AuthoredJourneyCursor.Verification.PERMITTED).isEmpty());
            assertEquals(0, frontier.nextGateOrdinal());
        }
    }

    @Test
    void waitsForTheAuthenticatedArrivalBeforePublishingItsFinalSegment() throws IOException {
        var fixture = forwardRoad();
        var key = new RoadAssetKey.Point(TO);
        var gate = fixture.pages().remove(key);
        var arcKey = ShardedNavigationPage.Key.adjacency(ref(0), ShardedNavigationPage.Kind.OUTGOING, 0);
        fixture.graph().missing.add(arcKey);
        try (var passages = new JourneyPassages()) {
            var builder = singleRoadWindow(fixture, passages);
            assertNull(builder.advanceGuided(new PathWork(1024)));
            assertEquals(arcKey, builder.awaitingPhysical());
            fixture.graph().missing.remove(arcKey);

            assertNull(builder.advanceGuided(new PathWork(1024)));
            assertEquals(Set.of(key), builder.awaiting());
            assertEquals(0, fixture.assets().activeLeases());

            fixture.pages().put(key, gate);
            var window = builder.advanceGuided(new PathWork(1024));
            assertEquals(gate, window.nodeGates().getFirst().arrival());
            assertEquals(PIECES, window.geometry().route().segments().size());
        }
    }

    @Test
    void rejectsLegacyGeometryInsideAProvenJourney() throws IOException {
        var fixture = forwardRoad();
        var key = new RoadAssetKey.Geometry(0, 0);
        var proof = (RoadIndex.Geometry) fixture.pages().get(key);
        fixture.pages().put(key, new RoadIndex.Geometry(proof.pieces()));
        try (var passages = new JourneyPassages()) {
            var builder = singleRoadWindow(fixture, passages);
            assertThrows(InvalidNavigationArtifactException.class, () -> builder.advanceGuided(new PathWork(1024)));
            assertEquals(0, fixture.assets().activeLeases());
        }
    }

    private static AuthoredJourneyCursor.Pose pose(int position) {
        return new AuthoredJourneyCursor.Pose(position(position), true);
    }

    private static AuthoredJourneyCursor singleRoadCursor(JourneyPassages passages, int queueLimit) throws IOException {
        var window = singleRoadWindow(forwardRoad(), passages).advanceGuided(new PathWork(1024));
        return new AuthoredJourneyCursor(window, 9, 0, pose(0), queueLimit);
    }

    private static void arriveWhileGeometryIsPending(AuthoredJourneyCursor frontier) {
        frontier.observe(9, 1, new AuthoredJourneyCursor.Pose(position(PIECES), false));
        trace(frontier, 512);
        assertEquals(0, frontier.nextGateOrdinal());
        frontier.observe(9, 2, pose(PIECES));
        assertEquals(AuthoredJourneyCursor.State.WAITING_FOR_GEOMETRY,
            frontier.advance(512, (from, to, traversal, portals, supported, floor) -> AuthoredJourneyCursor.Verification.PENDING));
    }

    private static AuthoredJourneyCursor.State trace(AuthoredJourneyCursor frontier, int allowance) {
        return frontier.advance(allowance,
            (from, to, traversal, portals, supported, floor) -> AuthoredJourneyCursor.Verification.PERMITTED);
    }

    private static GuidanceJourney journey(JourneyPassages passages, RoadFixture fixture) {
        return new GuidanceJourney(new NavigationRoute(List.of(position(0))), passages, null,
            new GuidanceJourney.Proof(ARTIFACT, 7, fixture.assets(), fixture.graph(), terminalRegion().target()));
    }

    private record RoadFixture(Map<RoadAssetKey, RoadIndex.Page> pages, PathPassage passage, PagedRoadTestAssets assets,
            PhysicalPages graph) {}

    private static RoadFixture forwardRoad() {
        var pages = new HashMap<RoadAssetKey, RoadIndex.Page>();
        var graph = new PhysicalPages();
        pages.put(new RoadAssetKey.Point(FROM), nodeGate(FROM, position(0), 0));
        pages.put(new RoadAssetKey.Point(TO), nodeGate(TO, position(PIECES), PIECES));
        return new RoadFixture(pages, road(pages, graph, 0, Direction.FORWARD), new PagedRoadTestAssets(pages), graph);
    }

    private static RoadIndex.Point nodeGate(UUID point, Vec3 position, int node) {
        return new RoadIndex.Point(new CompiledPathNetwork.Point(point, position, ref(node)), new RoadIndex.NodeGate(point, .25, .125));
    }

    private static void appendItinerary(JourneyPassages passages, List<PathPassage> roads) throws IOException {
        passages.append(terminal());
        for (var road : roads.reversed()) passages.append(road);
    }

    private static GuidanceJourney.WindowBuilder singleRoadWindow(RoadFixture fixture, JourneyPassages passages)
            throws IOException {
        appendItinerary(passages, List.of(fixture.passage()));
        return journey(passages, fixture).guidedWindow(null);
    }

    private static PathPassage road(Map<RoadAssetKey, RoadIndex.Page> pages, PhysicalPages graph, long id, Direction direction) {
        boolean forward = direction == Direction.FORWARD;
        var startId = forward ? FROM : TO;
        var endId = forward ? TO : FROM;
        var start = position(forward ? 0 : PIECES);
        var end = position(forward ? PIECES : 0);
        int count = forward ? PIECES : 4;
        var corridor = new RoadIndex.DirectedCorridor(CORRIDOR, direction, new Envelope(.75, 0, 2), Set.of(Traversal.WALK),
            start, List.of(new RoadIndex.CorridorWaypoint(CONTROL, start.lerp(end, (count - .25) / count))), end);
        for (int first = 0; first < count; first += RoadIndex.PIECES_PER_PAGE) {
            var pieces = new ArrayList<CompiledPathPiece>();
            var proofs = new ArrayList<RoadIndex.CorridorWitness>();
            for (int i = first; i < Math.min(count, first + RoadIndex.PIECES_PER_PAGE); i++) {
                int fromIndex = forward ? i : reverseNode(i);
                int toIndex = forward ? i + 1 : reverseNode(i + 1);
                var position = position(fromIndex);
                var to = position(toIndex);
                boolean last = i == count - 1;
                double cost = position.distanceTo(to);
                pieces.add(new CompiledPathPiece(position, TraversalType.WALK, cost, List.of(to), List.of()));
                var ends = forward && (last || i == 5)
                    ? List.of(position.lerp(to, .25), position.lerp(to, last ? .5 : .75), to) : List.of(to);
                var motion = new LinearMotion(PagedNavigationFile.movement(FORMAT), ends);
                var arc = new NavigationPage.Arc(ref(toIndex), TraversalType.WALK, cost, List.of(to), List.of(), motion);
                var transition = new RoadIndex.CorridorTransition(CORRIDOR, direction, RoadIndex.CORRIDOR_TRACE_SEMANTICS,
                    0, last ? 1 : 0, last ? List.of(new RoadIndex.CorridorCrossing(CONTROL, ends.size() - 1)) : List.of());
                proofs.add(new RoadIndex.CorridorWitness(graph.add(fromIndex, arc), transition));
            }
            pages.put(new RoadAssetKey.Geometry(id, first / RoadIndex.PIECES_PER_PAGE),
                new RoadIndex.Geometry(pieces, proofs, first == 0 ? corridor : null));
        }
        return new PathPassage(false, id, start, end, start.distanceTo(end), count,
            Math.ceilDiv(count, RoadIndex.PIECES_PER_PAGE), true, 0, new PassageOrigin(id, startId, LINK, endId, null));
    }

    private static PathPassage terminal() {
        var position = position(PIECES);
        return new PathPassage(true, 2, position, position, 0, 0, 0, true, 0,
            new PassageOrigin(2, TO, null, null, DestinationKey.of(terminalRegion())));
    }

    private static PositionRegion terminalRegion() {
        var position = position(PIECES);
        return new PositionRegion(position.x, position.y, position.z, 0, 0, 1);
    }

    private static Vec3 position(int index) { return new Vec3(index / 64.0, 1, 0); }
    private static int reverseNode(int index) { return Math.min(PIECES, (4 - index) * 64); }
    private static NavigationNodeRef ref(int index) {
        return new NavigationNodeRef(NavigationPageId.containing(position(index)), index);
    }

    private static final class PhysicalPages implements NavigationGraphAccess.Sharded {
        private final NavigationAccounting accounting = new NavigationAccounting();
        private final Map<Integer, List<NavigationPage.Arc>> outgoing = new HashMap<>();
        private final Set<ShardedNavigationPage.Key> missing = new HashSet<>();

        PhysicalArcRef add(int index, NavigationPage.Arc arc) {
            var arcs = outgoing.computeIfAbsent(index, ignored -> new ArrayList<>());
            long ordinal = arcs.size();
            arcs.add(arc);
            return new PhysicalArcRef(ref(index), ordinal);
        }

        @Override public NavigationArtifactIdentity identity() { return ARTIFACT; }

        @Override public NavigationPageLookup acquire(ShardedNavigationPage.Key key) {
            if (missing.contains(key)) return new NavigationPageLookup.Missing(key.coordinate());
            ShardedNavigationPage page = switch (key.kind()) {
                case NODES -> new ShardedNavigationPage.Nodes(key, IntStream.rangeClosed(0, PIECES).mapToObj(index ->
                    new ShardedNavigationPage.Node(new NavigationNode(index, position(index)),
                        outgoing.getOrDefault(index, List.of()).size(), 0)).toList());
                case OUTGOING -> new ShardedNavigationPage.Outgoing(key, outgoing.get(key.localNode()));
                case INCOMING, SEEDS -> throw new AssertionError("Unexpected incoming adjacency");
            };
            return new NavigationPageLookup.Available(new NavigationPageLease(page, accounting));
        }
    }
}
