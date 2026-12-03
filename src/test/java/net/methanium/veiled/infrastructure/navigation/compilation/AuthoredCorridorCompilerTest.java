package net.methanium.veiled.infrastructure.navigation.compilation;

import static net.methanium.veiled.infrastructure.navigation.compilation.PathCompilerFixtures.region;
import static net.methanium.veiled.infrastructure.navigation.geometry.NavigationMovementProfile.V5;
import static net.methanium.veiled.infrastructure.navigation.geometry.NavigationMovementProfile.V6;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import net.methanium.veiled.infrastructure.navigation.geometry.LinearMotion;
import net.methanium.veiled.infrastructure.navigation.geometry.WalkabilityEvaluator;
import net.methanium.veiled.infrastructure.navigation.geometry.WorldCollisionAdapter;
import net.methanium.veiled.infrastructure.navigation.graph.NavigationNode;
import net.methanium.veiled.infrastructure.navigation.graph.TraversalType;
import net.methanium.veiled.infrastructure.navigation.page.NavigationNodeRef;
import net.methanium.veiled.infrastructure.navigation.page.NavigationPage;
import net.methanium.veiled.infrastructure.navigation.page.NavigationPageId;
import net.methanium.veiled.infrastructure.navigation.page.PhysicalArcRef;
import net.methanium.veiled.infrastructure.navigation.page.ShardedNavigationFile;
import net.methanium.veiled.infrastructure.navigation.page.ShardedNavigationPage;
import net.methanium.veiled.infrastructure.navigation.path.CompiledPathNetwork.Point;
import net.methanium.veiled.infrastructure.persistence.h2.H2SourceDatabase;
import net.methanium.veiled.map.navigation.PathLink;
import net.methanium.veiled.map.navigation.PathPoint;
import net.methanium.veiled.map.persistence.AuthoredNavigation.Control;
import net.methanium.veiled.map.persistence.AuthoredNavigation.ControlRole;
import net.methanium.veiled.map.persistence.AuthoredNavigation.Corridor;
import net.methanium.veiled.map.persistence.AuthoredNavigation.Direction;
import net.methanium.veiled.map.persistence.AuthoredNavigation.Envelope;
import net.methanium.veiled.map.persistence.AuthoredNavigation.Gate;
import net.methanium.veiled.map.persistence.AuthoredNavigation.Owner;
import net.methanium.veiled.map.persistence.AuthoredNavigation.OwnerKind;
import net.methanium.veiled.map.persistence.AuthoredNavigation.Position;
import net.methanium.veiled.map.persistence.AuthoredNavigation.Traversal;
import net.methanium.veiled.map.persistence.PathSourceRepository;
import net.methanium.veiled.map.persistence.PathSourceRepository.Approach;
import net.methanium.veiled.map.persistence.PathSourceRepository.Configuration;
import net.methanium.veiled.map.persistence.PathSourceRepository.Destination;
import net.methanium.veiled.map.persistence.PathSourceRepository.DestinationKind;
import net.methanium.veiled.map.persistence.PathSourceRepository.Policy;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.Vec3;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

class AuthoredCorridorCompilerTest {
    private static final Runnable CHECKPOINT = () -> {};
    private static final List<Vec3> POSITIONS = List.of(new Vec3(2, 1, 2), new Vec3(3, 1, 2.5),
        new Vec3(3, 1, 2.125), new Vec3(3.75, 1, 2), new Vec3(3, 1, 1.875));
    private static final NavigationPageId PAGE = NavigationPageId.containing(POSITIONS.getFirst());
    private static final Corridor ROAD = new Corridor(new UUID(0, 100), new Owner(OwnerKind.LINK, new UUID(0, 101)),
        new Envelope(.5, 0, 2), Set.of(Traversal.WALK, Traversal.JUMP, Traversal.CLIMB));

    @TempDir Path scratch;

    @Test void bothDriversRejectTheShorterFieldShortcutAndProveEachDirectionIndependently() throws Exception {
        try (var physical = physical()) {
            var compiler = compiler(physical);
            var from = point(0);
            var to = point(3);
            var forward = request(from, to, Direction.FORWARD);
            var sync = new RecordingOutput();
            assertTrue(compiler.compileAuthored(from, forward, sync));
            assertEquals(List.of(new PhysicalArcRef(ref(0), 2), new PhysicalArcRef(ref(2), 0)), sync.arcs);
            assertEquals(List.of(forward.corridor().proof(0, 0, 0), forward.corridor().proof(0, 0, 0)), sync.proofs);

            try (var cpu = Executors.newSingleThreadExecutor(); var io = Executors.newSingleThreadExecutor()) {
                var async = compileAsync(compiler, from, forward, cpu, io);
                assertEquals(sync.arcs, async.arcs);
                assertEquals(sync.proofs, async.proofs);

                var reverse = request(to, from, Direction.REVERSE);
                var reversed = compileAsync(compiler, to, reverse, cpu, io);
                assertEquals(List.of(new PhysicalArcRef(ref(3), 0), new PhysicalArcRef(ref(4), 0)), reversed.arcs);
                assertEquals(List.of(reverse.corridor().proof(0, 0, 0), reverse.corridor().proof(0, 0, 0)), reversed.proofs);
            }
        }
    }

    @Test void reachesSupportedPoseInsideApproachRegionWithoutRequiringCenter() throws Exception {
        try (var physical = physical(); var db = H2SourceDatabase.create(Files.createDirectory(scratch.resolve("source")), 1)) {
            var compiler = compiler(physical);
            var from = point(0);
            var target = region(3.12, 1, 2.125, .15, .25);
            var source = db.repository();
            var actor = UUID.randomUUID();
            var base = source.createAuthoredMap(UUID.randomUUID(), UUID.randomUUID(), actor);
            var destination = new Destination(UUID.randomUUID(), DestinationKind.SPAWN, target);
            var approval = new Approach(UUID.randomUUID(), destination.id(), from.id());
            var corridor = new Corridor(UUID.randomUUID(), new Owner(OwnerKind.APPROACH, approval.id()),
                ROAD.envelope(), ROAD.traversals());
            var anchor = new Control(UUID.randomUUID(), corridor.id(), 1, new Position(3, 1, 2.125),
                ControlRole.TERMINAL_ANCHOR);
            var head = apply(source, base, actor, List.of(sourcePoint(from), destination, approval, corridor, anchor,
                gate(from), new Policy(destination.id(), Configuration.EXPLICIT)));

            LinearAuthoredCorridor.Request approach;
            try (var view = source.pin(head)) {
                approach = AuthoredCorridorInputs.approach(view, approval, destination, from, V6).orElseThrow();
            }
            var output = new RecordingOutput();
            assertTrue(compiler.compileAuthored(from, approach, output));
            assertEquals(ref(2), output.reached);
            assertEquals(List.of(new PhysicalArcRef(ref(0), 2)), output.arcs);

            var bend = new Control(UUID.randomUUID(), corridor.id(), 0, new Position(2.5, 1, 2.0625), ControlRole.WAYPOINT);
            var shaped = apply(source, head, actor, List.of(bend));
            try (var view = source.pin(shaped)) {
                var ordered = AuthoredCorridorInputs.approach(view, approval, destination, from, V6).orElseThrow();
                var result = new RecordingOutput();
                assertTrue(compiler.compileAuthored(from, ordered, result));
                assertEquals(ref(2), result.reached);
                assertEquals(List.of(new LinearAuthoredCorridor.Crossing(bend.id(), 0)), result.proofs.getFirst().crossings());
            }

            var alreadyThere = point(2);
            var shortCorridor = new LinearAuthoredCorridor(ROAD, Direction.FORWARD, alreadyThere.position(),
                alreadyThere.position(), V6);
            var zero = new LinearAuthoredCorridor.Request(shortCorridor, gate(alreadyThere),
                new LinearAuthoredCorridor.RegionGoal(target.target()));
            var empty = new RecordingOutput();
            assertTrue(compiler.compileAuthored(alreadyThere, zero, empty));
            assertEquals(ref(2), empty.reached);
            assertTrue(empty.arcs.isEmpty());
        }
    }

    @Test void pinnedRequestsRequireGatesAndLoadOrderedControls() throws Exception {
        var from = point(0);
        var to = point(3);
        var link = new PathLink(ROAD.owner().id(), from.id(), to.id(), PathLink.Direction.BOTH);
        var actor = UUID.randomUUID();
        try (var db = H2SourceDatabase.create(Files.createDirectory(scratch.resolve("source")), 1)) {
            var source = db.repository();
            var initial = source.createAuthoredMap(UUID.randomUUID(), UUID.randomUUID(), actor);
            var plain = apply(source, initial, actor, List.of(sourcePoint(from), sourcePoint(to),
                new PathSourceRepository.Link(link), ROAD, gate(from)));
            try (var view = source.pin(plain)) {
                assertTrue(AuthoredCorridorInputs.link(view, link, Direction.FORWARD, from, to, V6).isEmpty());
            }

            var gated = apply(source, plain, actor, List.of(gate(to)));
            var shaped = apply(source, gated, actor, List.of(new Control(UUID.randomUUID(), ROAD.id(), 0,
                new Position(3, 1, 2.5), ControlRole.WAYPOINT)));
            try (var old = source.pin(gated); var current = source.pin(shaped)) {
                assertTrue(AuthoredCorridorInputs.link(old, link, Direction.FORWARD, from, to, V6).isPresent());
                assertTrue(AuthoredCorridorInputs.link(old, link, Direction.REVERSE, to, from, V6).isPresent());
                var request = AuthoredCorridorInputs.link(current, link, Direction.FORWARD, from, to, V6).orElseThrow();
                assertEquals(1, request.corridor().finalSection());
            }
        }
    }

    @Test void rejectsMissingMotionWrongProfileJumpAndHiddenExcursion() {
        var corridor = request(point(0), point(3), Direction.FORWARD).corridor();
        var from = point(0).position();
        var to = point(2).position();
        var passage = List.of(to);
        assertTrue(corridor.transitions(from, new NavigationPage.Arc(ref(2), TraversalType.WALK, 2, passage, List.of()), 0).isEmpty());
        assertTrue(corridor.transitions(from, new NavigationPage.Arc(ref(2), TraversalType.JUMP, 2, passage, List.of()), 0).isEmpty());
        assertTrue(corridor.transitions(from, new NavigationPage.Arc(ref(2), TraversalType.WALK, 2, passage, List.of(),
            new LinearMotion(V5, passage)), 0).isEmpty());
        assertTrue(corridor.transitions(from, certified(2, 2, new Vec3(2.5, 1, 2.5), to), 0).isEmpty());
        assertEquals(1, corridor.transitions(from, arc(2, 2), 0).size());
        assertTrue(corridor.transitions(new Vec3(1.875, 1, 2), arc(2, 2), 0).isEmpty());
        assertTrue(corridor.transitions(new Vec3(3, 1, Math.nextUp(2.2)), arc(2, 2), 0).isEmpty());
        assertTrue(corridor.transitions(new Vec3(3, 2, 2), arc(2, 2), 0).isEmpty());
    }

    @Test void usesVerifiedWalkSegmentsBeforeDisplaySimplification() {
        var evaluator = new WalkabilityEvaluator(new WorldCollisionAdapter() {
            @Override public boolean loaded(AABB box) { return true; }
            @Override public List<AABB> collisions(AABB box) {
                return List.of(new AABB(0, 0, 0, 16, 1, 16));
            }
        }, WalkabilityEvaluator.STANDARD_BODY_WIDTH, WalkabilityEvaluator.STANDARD_BODY_HEIGHT);
        var from = new Vec3(2, 1, 2);
        var to = new Vec3(2.5, 1, 2);
        var verified = new ArrayList<Vec3>();
        var passage = evaluator.walk(from, to, verified).orElseThrow();
        assertEquals(List.of(to), passage);
        assertEquals(List.of(new Vec3(2.125, 1, 2), new Vec3(2.25, 1, 2), new Vec3(2.375, 1, 2), to), verified);
        assertTrue(new LinearMotion(V6, verified).matches(passage));
    }

    @Test void retainsASecondStateAtTheStartNodeAfterAReturningBend() throws Exception {
        var positions = List.of(new Vec3(2, 1, 2), new Vec3(3, 1, 2), new Vec3(2, 1, 2.0625));
        var from = new Point(new UUID(0, 1), positions.getFirst(), ref(0));
        var to = new Point(new UUID(0, 2), positions.getLast(), ref(2));
        var turn = waypoint(200, 3, 2);
        var corridor = new LinearAuthoredCorridor(ROAD, Direction.FORWARD, from.position(), List.of(turn), to.position(), V6);
        var request = new LinearAuthoredCorridor.Request(corridor, gate(from),
            new LinearAuthoredCorridor.PointGoal(to.binding(), to.position(), gate(to)));
        var arcs = List.of(List.of(certified(2, .125, to.position()), certified(1, 1, turn.position())),
            List.of(certified(0, 1, from.position())), List.<NavigationPage.Arc>of());
        assertEquals(List.of(0, 1), corridor.transitions(from.position(), arcs.getFirst().getLast(), 0)
            .stream().map(LinearAuthoredCorridor.Transition::section).toList());
        try (var physical = physical(positions, arcs, List.of(List.of(ref(1)), List.of(ref(0)), List.of(ref(0))))) {
            var compiler = compiler(physical);
            var expected = List.of(new PhysicalArcRef(ref(0), 1), new PhysicalArcRef(ref(1), 0), new PhysicalArcRef(ref(0), 0));
            var output = new RecordingOutput();
            assertTrue(compiler.compileAuthored(from, request, output));
            assertEquals(expected, output.arcs);
            assertEquals(List.of(new LinearAuthoredCorridor.Crossing(turn.id(), 0)), output.proofs.getFirst().crossings());
            assertEquals(List.of(1, 1, 1), output.proofs.stream().map(LinearAuthoredCorridor.Proof::toSection).toList());

            try (var cpu = Executors.newSingleThreadExecutor(); var io = Executors.newSingleThreadExecutor()) {
                var async = compileAsync(compiler, from, request, cpu, io);
                assertEquals(expected, async.arcs);
                assertEquals(output.proofs, async.proofs);
            }
        }
    }

    private static RecordingOutput compileAsync(PathConnectionCompiler compiler, Point from,
            LinearAuthoredCorridor.Request request, java.util.concurrent.Executor cpu, java.util.concurrent.Executor io)
            throws Exception {
        var work = new NavigationCompileSteps<Boolean>(cpu, io, CHECKPOINT);
        var result = new RecordingOutput();
        work.io(() -> compiler.compileAuthored(from, request, result, work, work::complete));
        assertTrue(work.settledResult().get(15, TimeUnit.SECONDS));
        return result;
    }

    @Test void provesBothCrossingsInOrderAcrossCertifiedSegments() {
        var start = new Vec3(2, 1, 2);
        var end = new Vec3(3.75, 1, 2);
        var first = waypoint(201, 2.5, 2);
        var second = waypoint(202, 3.25, 2);
        var corridor = new LinearAuthoredCorridor(ROAD, Direction.FORWARD, start, List.of(first, second), end, V6);
        var transitions = corridor.transitions(start, certified(3, 2, new Vec3(2.75, 1, 2), end), 0);
        var transition = transitions.getLast();
        assertEquals(2, transition.section());
        assertEquals(List.of(new LinearAuthoredCorridor.Crossing(first.id(), 0),
            new LinearAuthoredCorridor.Crossing(second.id(), 1)), corridor.proof(0, 2, transition.trace()).crossings());

        var singleSegment = corridor.transitions(start, certified(3, 2, end), 0).getLast();
        assertEquals(2, singleSegment.section());
        assertEquals(List.of(new LinearAuthoredCorridor.Crossing(first.id(), 0),
            new LinearAuthoredCorridor.Crossing(second.id(), 0)), corridor.proof(0, 2, singleSegment.trace()).crossings());

        var reverse = new LinearAuthoredCorridor(ROAD, Direction.REVERSE, end, List.of(second, first), start, V6);
        var reversed = reverse.transitions(end, certified(0, 2, start), 0).getLast();
        assertEquals(2, reversed.section());
        assertEquals(List.of(new LinearAuthoredCorridor.Crossing(second.id(), 0),
            new LinearAuthoredCorridor.Crossing(first.id(), 0)), reverse.proof(0, 2, reversed.trace()).crossings());
    }

    @Test void rejectsAnUncoveredChordAndACrossingOutsideTheGateAperture() {
        var start = new Vec3(2, 1, 2);
        var end = new Vec3(3, 1, 3);
        var turn = waypoint(203, 3, 2);
        var corner = new LinearAuthoredCorridor(ROAD, Direction.FORWARD, start, List.of(turn), end, V6);
        assertTrue(corner.transitions(start, certified(3, 2, end), 0).isEmpty());
        assertEquals(1, corner.transitions(start, certified(3, 2, turn.position(), end), 0).getLast().section());

        var straight = new LinearAuthoredCorridor(ROAD, Direction.FORWARD, start, List.of(turn), new Vec3(3.75, 1, 2), V6);
        var before = new Vec3(2.75, 1, 2.1875);
        var after = new Vec3(3.25, 1, 2.1875);
        assertTrue(straight.transitions(before, certified(3, 1, after), 0).stream().noneMatch(step -> step.section() == 1));

        var pastGate = new Vec3(3.0625, 1, 2);
        assertEquals(List.of(0), straight.transitions(pastGate, certified(0, 1, start), 0)
            .stream().map(LinearAuthoredCorridor.Transition::section).toList());
    }

    @Test void oneContactCannotAdvanceTwoGatesAtTheSameTime() {
        var corridor = new LinearAuthoredCorridor(ROAD, Direction.FORWARD, new Vec3(2, 1, 2),
            List.of(waypoint(204, 2.5, 2), waypoint(205, 2.5, 2.0625)), new Vec3(3, 1, 2.0625), V6);
        var from = new Vec3(2.4375, 1, 2.03125);
        var end = new Vec3(2.5625, 1, 2.09375);
        assertEquals(List.of(1), corridor.transitions(from, certified(3, 1, end), 0)
            .stream().map(LinearAuthoredCorridor.Transition::section).toList());
    }

    private static LinearAuthoredCorridor.Waypoint waypoint(long id, double x, double z) {
        return new LinearAuthoredCorridor.Waypoint(new UUID(0, id), new Vec3(x, 1, z));
    }

    private PathConnectionCompiler compiler(ShardedNavigationFile physical) {
        return new PathConnectionCompiler(new PathNetworkCompiler.RouteInput(
            new CompilationNavigationPages(physical, CHECKPOINT), scratch, CHECKPOINT));
    }

    private ShardedNavigationFile physical() throws Exception {
        var arcs = List.of(List.of(
            new NavigationPage.Arc(ref(3), TraversalType.JUMP, 2, List.of(POSITIONS.get(3)), List.of()),
            arc(1, 1.2), arc(2, 3)),
            List.of(arc(3, 1.2)), List.of(arc(3, 3)), List.of(arc(4, 3)), List.of(arc(0, 3)));
        var incoming = List.of(List.of(ref(4)), List.of(ref(0)), List.of(ref(0)),
            List.of(ref(0), ref(1), ref(2)), List.of(ref(3)));
        return physical(POSITIONS, arcs, incoming);
    }

    private ShardedNavigationFile physical(List<Vec3> positions, List<List<NavigationPage.Arc>> arcs,
            List<List<NavigationNodeRef>> incoming) throws Exception {
        var nodes = new ArrayList<ShardedNavigationPage.Node>();
        for (int i = 0; i < arcs.size(); i++) {
            nodes.add(new ShardedNavigationPage.Node(new NavigationNode(i, positions.get(i)), arcs.get(i).size(),
                incoming.get(i).size()));
        }

        var pages = new ArrayList<ShardedNavigationPage>();
        pages.add(new ShardedNavigationPage.Nodes(ShardedNavigationPage.Key.nodes(PAGE, 0), nodes));
        for (int i = 0; i < arcs.size(); i++) {
            var out = ShardedNavigationPage.Key.adjacency(ref(i), ShardedNavigationPage.Kind.OUTGOING, 0);
            var in = ShardedNavigationPage.Key.adjacency(ref(i), ShardedNavigationPage.Kind.INCOMING, 0);
            if (!arcs.get(i).isEmpty()) pages.add(new ShardedNavigationPage.Outgoing(out, arcs.get(i)));
            if (!incoming.get(i).isEmpty()) pages.add(new ShardedNavigationPage.Incoming(in, incoming.get(i)));
        }

        var path = scratch.resolve("physical.bin");
        return ShardedNavigationFile.open(path, ShardedNavigationFile.write(path, pages, CHECKPOINT), CHECKPOINT);
    }

    private static NavigationPage.Arc arc(int index, double cost) {
        return certified(index, cost, POSITIONS.get(index));
    }

    private static NavigationPage.Arc certified(int index, double cost, Vec3... ends) {
        var points = List.of(ends);
        return new NavigationPage.Arc(ref(index), TraversalType.WALK, cost, List.of(points.getLast()), List.of(),
            new LinearMotion(V6, points));
    }

    private static PathSourceRepository.Revision apply(PathSourceRepository source, PathSourceRepository.Revision base,
            UUID actor, List<PathSourceRepository.Value> values) {
        var changes = values.stream().<PathSourceRepository.Change>map(PathSourceRepository.Put::new).toList();
        var applied = source.edit(new PathSourceRepository.Edit(base, UUID.randomUUID(), actor, changes), 16);
        var outcome = assertInstanceOf(PathSourceRepository.Confirmed.class, applied).outcome();
        assertEquals(PathSourceRepository.OutcomeKind.APPLIED, outcome.kind());
        return outcome.committed().orElseThrow();
    }

    private static NavigationNodeRef ref(int index) {
        return new NavigationNodeRef(PAGE, 0, index);
    }

    private static Point point(int index) {
        return new Point(new UUID(0, index + 1), POSITIONS.get(index), ref(index));
    }

    private static PathSourceRepository.Point sourcePoint(Point point) {
        var position = point.position();
        return new PathSourceRepository.Point(new PathPoint(point.id(), position.x, position.y, position.z));
    }

    private static Gate gate(Point point) {
        return new Gate(new UUID(1, point.id().getLeastSignificantBits()), point.id(), 0, 0);
    }

    private static LinearAuthoredCorridor.Request request(Point from, Point to, Direction direction) {
        var corridor = new LinearAuthoredCorridor(ROAD, direction, from.position(), to.position(), V6);
        return new LinearAuthoredCorridor.Request(corridor, gate(from),
            new LinearAuthoredCorridor.PointGoal(to.binding(), to.position(), gate(to)));
    }

    private static final class RecordingOutput implements PathConnectionCompiler.AuthoredOutput {
        private final List<PhysicalArcRef> arcs = new ArrayList<>();
        private final List<LinearAuthoredCorridor.Proof> proofs = new ArrayList<>();
        private NavigationNodeRef reached;

        @Override public void begin(NavigationNodeRef reached) { this.reached = reached; }

        @Override public void accept(PhysicalArcRef arc, LinearAuthoredCorridor.Proof proof) {
            arcs.add(arc);
            proofs.add(proof);
        }

        @Override public void end() {}
    }
}
