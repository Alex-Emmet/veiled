package net.methanium.veiled.infrastructure.navigation.path;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.IOException;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.stream.IntStream;
import net.methanium.veiled.infrastructure.navigation.geometry.NavigationObstacles;
import net.methanium.veiled.infrastructure.navigation.geometry.NavigationSeedGeometry;
import net.methanium.veiled.infrastructure.navigation.geometry.NavigationSeedValidator;
import net.methanium.veiled.infrastructure.navigation.geometry.WalkabilityEvaluator;
import net.methanium.veiled.infrastructure.navigation.page.NavigationArtifactIdentity;
import net.methanium.veiled.infrastructure.navigation.page.NavigationGraphAccess;
import net.methanium.veiled.infrastructure.navigation.page.NavigationPageLease;
import net.methanium.veiled.infrastructure.navigation.page.NavigationPageLookup;
import net.methanium.veiled.infrastructure.navigation.page.PagedNavigationFile;
import net.methanium.veiled.infrastructure.navigation.page.PhysicalArcRef;
import net.methanium.veiled.infrastructure.navigation.path.AuthoredJourneyCursor.Pose;
import net.methanium.veiled.infrastructure.navigation.path.AuthoredJourneyCursor.State;
import net.methanium.veiled.infrastructure.navigation.path.AuthoredJourneyCursor.Verification;
import net.methanium.veiled.infrastructure.navigation.storage.NavigationAccounting;
import net.methanium.veiled.map.model.position.PositionRegion;
import net.methanium.veiled.map.navigation.DestinationKey;
import net.methanium.veiled.map.persistence.AuthoredNavigation.Direction;
import net.methanium.veiled.map.persistence.AuthoredNavigation.Envelope;
import net.methanium.veiled.map.persistence.AuthoredNavigation.Traversal;
import net.methanium.veiled.spatial.navigation.NavigationRoute;
import net.methanium.veiled.spatial.navigation.TraversalType;
import net.methanium.veiled.spatial.navigation.page.LinearMotion;
import net.methanium.veiled.spatial.navigation.page.NavigationMovementProfile;
import net.methanium.veiled.spatial.navigation.page.NavigationNode;
import net.methanium.veiled.spatial.navigation.page.NavigationNodeRef;
import net.methanium.veiled.spatial.navigation.page.NavigationPage;
import net.methanium.veiled.spatial.navigation.page.NavigationPageId;
import net.methanium.veiled.spatial.navigation.page.ShardedNavigationPage;
import net.methanium.veiled.spatial.navigation.path.RoadAssetKey;
import net.minecraft.core.BlockPos;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.Vec3;
import org.junit.jupiter.api.Test;

// A ground zigzag of half-block jogs feeds half-block stairs to a gated platform, then a short road to the destination.
class AuthoredJourneyCursorTest {
    private static final UUID FROM = new UUID(0, 1);
    private static final UUID MIDDLE = new UUID(0, 2);
    private static final UUID TO = new UUID(0, 3);
    private static final int FORMAT = PagedNavigationFile.CORRIDOR_ENVELOPE_FORMAT;
    private static final NavigationArtifactIdentity ARTIFACT =
        new NavigationArtifactIdentity("1".repeat(64), FORMAT, PagedNavigationFile.movement(FORMAT).id());
    private static final double SPRINT = .28;
    private static final BlockPos DOOR = new BlockPos(7, 3, 2);

    private static final List<AABB> BLOCKS = List.of(new AABB(-4, 0, -4, 14, 1, 8),
        new AABB(4, 1, 0, 5, 1.5, 4), new AABB(5, 1, 0, 6, 2, 4), new AABB(6, 1, 0, 10, 2.5, 4));
    private static final NavigationSeedGeometry GEOMETRY = new NavigationSeedGeometry(new NavigationObstacles(BLOCKS),
        Set.of(), Set.of(), Set.of(), Set.of(ChunkPos.pack(-1, -1), ChunkPos.pack(0, -1), ChunkPos.pack(-1, 0), ChunkPos.pack(0, 0)));

    private static final List<Vec3> NODES = List.of(new Vec3(.5, 1, 0), new Vec3(1, 1, 1.5), new Vec3(2, 1, 2),
        new Vec3(3.5, 1, 2), new Vec3(4.125, 1.5, 2), new Vec3(5.125, 2, 2), new Vec3(6.5, 2.5, 2), new Vec3(8.5, 2.5, 2));
    private static final List<List<Vec3>> MOTION = List.of(
        List.of(new Vec3(.5, 1, 1), new Vec3(1, 1, 1), NODES.get(1)),
        List.of(new Vec3(1, 1, 2), NODES.get(2)),
        List.of(new Vec3(3, 1, 2), NODES.get(3)),
        List.of(new Vec3(3.625, 1, 2), new Vec3(3.625, 1.5, 2), NODES.get(4)),
        List.of(new Vec3(4.625, 1.5, 2), new Vec3(4.625, 2, 2), NODES.get(5)),
        List.of(new Vec3(5.625, 2, 2), new Vec3(5.625, 2.5, 2), NODES.get(6)),
        List.of(new Vec3(7.5, 2.5, 2), NODES.get(7)));
    private static final int GATED_SPANS = 16;

    @Test
    void steppedAndCornerCutMovementAdvancesThroughMicrosegmentsAndGates() throws IOException {
        try (var passages = new JourneyPassages()) {
            var cursor = cursor(passages, Set.of());
            var samples = walk(new Vec3(.5, 0, 0), new Vec3(1, 0, 2), new Vec3(5.9, 0, 2), new Vec3(6.5, 0, 2.25),
                new Vec3(8.5, 0, 2));
            assertTrue(samples.stream().anyMatch(pose -> pose.feet().y == 1.5), "The walk includes an auto-step");

            var state = follow(cursor, samples, Set.of());
            assertEquals(State.COMPLETE, state);
            assertEquals(2, cursor.nextGateOrdinal());
        }
    }

    @Test
    void cornerCutJogAdvancesWithinOneObservation() throws IOException {
        try (var passages = new JourneyPassages()) {
            var cursor = cursor(passages, Set.of());
            var samples = walk(new Vec3(.5, 0, 0), new Vec3(1, 0, 2), new Vec3(2.5, 0, 2));
            assertEquals(State.TRACKING, follow(cursor, samples, Set.of()));
            assertEquals(5, cursor.sourceSegment());
        }
    }

    @Test
    void retreatingBehindACutCornerKeepsTracking() throws IOException {
        try (var passages = new JourneyPassages()) {
            var cursor = cursor(passages, Set.of());
            var samples = walk(new Vec3(.5, 0, 0), new Vec3(1.3, 0, 1.2), new Vec3(1.3, 0, .4));
            assertEquals(State.TRACKING, follow(cursor, samples, Set.of()));
            assertTrue(cursor.sourceSegment() <= 2);
            assertEquals(samples.getLast().feet(), cursor.tracedFeet());
        }
    }

    @Test
    void autoStepAdvancesPastTheRiser() throws IOException {
        try (var passages = new JourneyPassages()) {
            var cursor = cursor(passages, Set.of());
            var samples = walk(new Vec3(.5, 0, 0), new Vec3(1, 0, 2), new Vec3(4.4, 0, 2));
            assertEquals(1.5, samples.getLast().feet().y);
            assertEquals(State.TRACKING, follow(cursor, samples, Set.of()));
            assertEquals(10, cursor.sourceSegment());
            assertEquals(samples.getLast().feet(), cursor.tracedFeet());
        }
    }

    @Test
    void movementOutsideTheAuthoredCorridorDoesNotAdvance() throws IOException {
        try (var passages = new JourneyPassages()) {
            var cursor = cursor(passages, Set.of());
            var samples = walk(new Vec3(.5, 0, 0), new Vec3(.5, 0, .75), new Vec3(-2.5, 0, .75));
            assertEquals(State.REATTACH, follow(cursor, samples, Set.of()));
            assertEquals(0, cursor.sourceSegment());
            assertEquals(0, cursor.nextGateOrdinal());
        }
    }

    @Test
    void passingOutsideTheGateRadiusDoesNotAdvanceTheGate() throws IOException {
        try (var passages = new JourneyPassages()) {
            var cursor = cursor(passages, Set.of());
            var samples = walk(new Vec3(.5, 0, 0), new Vec3(1, 0, 2), new Vec3(5.9, 0, 2), new Vec3(6.5, 0, 2.6),
                new Vec3(8.5, 0, 2.6));
            assertNotEquals(State.COMPLETE, follow(cursor, samples, Set.of()));
            assertEquals(GATED_SPANS - 1, cursor.sourceSegment());
            assertEquals(0, cursor.nextGateOrdinal());
        }
    }

    @Test
    void aLockedPortalBlocksProgressAfterTheGate() throws IOException {
        try (var passages = new JourneyPassages()) {
            var locked = Set.of(DOOR);
            var cursor = cursor(passages, locked);
            var samples = walk(new Vec3(.5, 0, 0), new Vec3(1, 0, 2), new Vec3(5.9, 0, 2), new Vec3(6.5, 0, 2.25),
                new Vec3(8.5, 0, 2));
            assertEquals(State.BLOCKED, follow(cursor, samples, locked));
            assertEquals(GATED_SPANS, cursor.sourceSegment());
            assertEquals(1, cursor.nextGateOrdinal());
        }
    }

    @Test
    void anUnsupportedRiseThroughTheStairsDoesNotAdvance() throws IOException {
        try (var passages = new JourneyPassages()) {
            var cursor = cursor(passages, Set.of());
            var samples = new ArrayList<>(walk(new Vec3(.5, 0, 0), new Vec3(1, 0, 2), new Vec3(3.6, 0, 2)));
            samples.add(new Pose(new Vec3(5.3, 2, 2), true));
            assertEquals(State.BLOCKED, follow(cursor, samples, Set.of()));
            assertTrue(cursor.sourceSegment() <= 8);
            assertTrue(cursor.tracedFeet().x < 4);
        }
    }

    private static State follow(AuthoredJourneyCursor cursor, List<Pose> samples, Set<BlockPos> locked) {
        var movement = movement(locked);
        State state = State.TRACKING;
        for (int i = 0; i < samples.size(); i++) {
            cursor.observe(9, i + 1, samples.get(i));
            state = cursor.advance(512, movement);
            if (state == State.REATTACH || state == State.COMPLETE) return state;
        }
        return state;
    }

    // Mirrors the client verifier: continuous observed collision, locked portals and supported landings.
    private static AuthoredJourneyCursor.Movement movement(Set<BlockPos> locked) {
        var validator = new NavigationSeedValidator(Vec3.ZERO, false, GEOMETRY, null, locked);
        var walkability = new WalkabilityEvaluator(GEOMETRY, NavigationMovementProfile.BODY_WIDTH, NavigationMovementProfile.BODY_HEIGHT);
        return (from, to, traversal, portals, supported, landing) -> portals.stream().anyMatch(locked::contains)
            || !validator.allowsObservedMovement(from, to)
            || supported && (landing == null ? !walkability.standing(to) : !walkability.standingOn(to, landing.y))
            ? Verification.BLOCKED : Verification.PERMITTED;
    }

    // Samples a sprinting player each tick; feet rise onto any step under the body like Minecraft's auto-step.
    private static List<Pose> walk(Vec3... corners) {
        var poses = new ArrayList<Pose>();
        double carried = SPRINT;
        for (int i = 0; i + 1 < corners.length; i++) {
            var from = corners[i];
            var delta = corners[i + 1].subtract(from);
            double length = delta.horizontalDistance();
            double along = carried;
            for (; along < length; along += SPRINT) poses.add(feet(from.add(delta.scale(along / length))));
            carried = along - length;
        }
        poses.add(feet(corners[corners.length - 1]));
        return poses;
    }

    private static Pose feet(Vec3 column) {
        double radius = NavigationMovementProfile.BODY_WIDTH / 2;
        double floor = BLOCKS.stream().filter(box -> box.minX < column.x + radius && box.maxX > column.x - radius
            && box.minZ < column.z + radius && box.maxZ > column.z - radius).mapToDouble(box -> box.maxY).max().orElseThrow();
        return new Pose(new Vec3(column.x, floor, column.z), true);
    }

    private static AuthoredJourneyCursor cursor(JourneyPassages passages, Set<BlockPos> locked) throws IOException {
        var pages = new HashMap<RoadAssetKey, RoadIndex.Page>();
        var graph = new PhysicalPages();
        for (var point : List.of(FROM, MIDDLE, TO)) {
            var node = point == FROM ? 0 : point == MIDDLE ? 6 : 7;
            pages.put(new RoadAssetKey.Point(point), new RoadIndex.Point(
                new CompiledPathNetwork.Point(point, NODES.get(node), ref(node)), new RoadIndex.NodeGate(point, .375, .125)));
        }
        var first = road(pages, graph, 0, FROM, MIDDLE, 0, 6, List.of());
        var second = road(pages, graph, 1, MIDDLE, TO, 6, 7, locked.isEmpty() ? List.of() : List.of(DOOR));
        var target = new PositionRegion(NODES.getLast().x, NODES.getLast().y, NODES.getLast().z, 0, 0, 1);
        passages.append(new PathPassage(true, 2, NODES.getLast(), NODES.getLast(), 0, 0, 0, true, 0,
            new PassageOrigin(2, TO, null, null, DestinationKey.of(target))));
        passages.append(second);
        passages.append(first);

        var journey = new GuidanceJourney(new NavigationRoute(List.of(NODES.getFirst())), passages, null,
            new GuidanceJourney.Proof(ARTIFACT, 7, new PagedRoadTestAssets(pages), graph, target.target()));
        var window = journey.guidedWindow(null).advanceGuided(new PathWork(1024));
        assertTrue(window.geometry().last());
        return new AuthoredJourneyCursor(window, 9, 0, new Pose(NODES.getFirst(), true), 256);
    }

    private static PathPassage road(Map<RoadAssetKey, RoadIndex.Page> pages, PhysicalPages graph, long id, UUID from, UUID to,
            int firstNode, int lastNode, List<BlockPos> portals) {
        var corridorId = new UUID(1, id);
        var start = NODES.get(firstNode);
        var end = NODES.get(lastNode);
        var corridor = new RoadIndex.DirectedCorridor(corridorId, Direction.FORWARD, new Envelope(2.5, 1.5, 2.5),
            Set.of(Traversal.WALK), start, List.of(), end);
        var pieces = new ArrayList<CompiledPathPiece>();
        var proofs = new ArrayList<RoadIndex.CorridorWitness>();
        for (int node = firstNode; node < lastNode; node++) {
            var position = NODES.get(node);
            var ends = MOTION.get(node);
            double cost = TraversalType.WALK.passageCost(position, ends);
            pieces.add(new CompiledPathPiece(position, TraversalType.WALK, cost, ends, portals));
            var arc = new NavigationPage.Arc(ref(node + 1), TraversalType.WALK, cost, ends, portals,
                new LinearMotion(PagedNavigationFile.movement(FORMAT), ends));
            proofs.add(new RoadIndex.CorridorWitness(graph.add(node, arc), new RoadIndex.CorridorTransition(corridorId,
                Direction.FORWARD, RoadIndex.CORRIDOR_TRACE_SEMANTICS, 0, 0, List.of())));
        }
        pages.put(new RoadAssetKey.Geometry(id, 0), new RoadIndex.Geometry(pieces, proofs, corridor));
        return new PathPassage(false, id, start, end, start.distanceTo(end), pieces.size(), 1, true, 0,
            new PassageOrigin(id, from, new UUID(2, id), to, null));
    }

    // Pages are four blocks wide, so nodes take local identifiers within their page.
    private static NavigationNodeRef ref(int index) {
        var page = NavigationPageId.containing(NODES.get(index));
        return new NavigationNodeRef(page, members(page).indexOf(index));
    }

    private static List<Integer> members(NavigationPageId page) {
        return IntStream.range(0, NODES.size()).filter(index -> NavigationPageId.containing(NODES.get(index)).equals(page))
            .boxed().toList();
    }

    private static final class PhysicalPages implements NavigationGraphAccess.Sharded {
        private final NavigationAccounting accounting = new NavigationAccounting();
        private final Map<Integer, List<NavigationPage.Arc>> outgoing = new HashMap<>();

        PhysicalArcRef add(int index, NavigationPage.Arc arc) {
            var arcs = outgoing.computeIfAbsent(index, ignored -> new ArrayList<>());
            arcs.add(arc);
            return new PhysicalArcRef(ref(index), arcs.size() - 1);
        }

        @Override public NavigationArtifactIdentity identity() { return ARTIFACT; }

        @Override public NavigationPageLookup acquire(ShardedNavigationPage.Key key) {
            var members = members(key.coordinate());
            ShardedNavigationPage page = switch (key.kind()) {
                case NODES -> new ShardedNavigationPage.Nodes(key, IntStream.range(0, members.size()).mapToObj(local ->
                    new ShardedNavigationPage.Node(new NavigationNode(local, NODES.get(members.get(local))),
                        outgoing.getOrDefault(members.get(local), List.of()).size(), 0)).toList());
                case OUTGOING -> new ShardedNavigationPage.Outgoing(key, outgoing.get(members.get(key.localNode())));
                case INCOMING, SEEDS -> throw new AssertionError("Unexpected incoming adjacency");
            };
            return new NavigationPageLookup.Available(new NavigationPageLease(page, accounting));
        }
    }
}
