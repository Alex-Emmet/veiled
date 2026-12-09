package net.methanium.veiled.infrastructure.persistence.h2;

import static net.methanium.veiled.map.authoring.MapEditorAction.*;
import static net.methanium.veiled.map.persistence.PathSourceRepository.*;
import static org.junit.jupiter.api.Assertions.*;

import java.nio.file.Path;
import java.util.List;
import java.util.UUID;
import net.methanium.veiled.map.authoring.PathCorridorEdit;
import net.methanium.veiled.map.model.position.PositionRegion;
import net.methanium.veiled.map.navigation.NavigationRoutingPolicy;
import net.methanium.veiled.map.navigation.PathPoint;
import net.methanium.veiled.map.persistence.AuthoredNavigation.*;
import net.methanium.veiled.map.navigation.PathLink;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

class PathAuthoringOperationTest {
    private static final Allowance PAGE = new Allowance(32, 8192, 64);
    private final UUID actor = UUID.randomUUID();

    @TempDir Path directory;

    @Test
    void canonicalShapedRetryAndSplitPreservePinnedSectionCoverage() throws Exception {
        var map = UUID.randomUUID();
        var a = new UUID(0, 10);
        var b = new UUID(0, 20);
        var link = UUID.randomUUID();
        var corridor = UUID.randomUUID();
        var waypoint = UUID.randomUUID();
        var entry = UUID.randomUUID();
        var control = new Control(waypoint, corridor, 12, new Position(8, 64, 70), ControlRole.WAYPOINT);
        var binding = new EntryBinding(UUID.randomUUID(), entry, corridor, Direction.FORWARD,
            new ShapeLocation(a, waypoint, 0.1), new ShapeLocation(a, waypoint, 0.25));
        var envelope = new Envelope(3, 1, 3);
        var moves = java.util.Set.of(Traversal.WALK);
        var visible = Cell.containing(8, 64, 70);
        var shapeAllowance = new Allowance(16, 32_768, 256);

        try (var db = H2SourceDatabase.create(directory, 2)) {
            var store = db.repository();
            var initial = store.createAuthoredMap(map, UUID.randomUUID(), actor);
            var head = receipt(store.edit(new Edit(initial, UUID.randomUUID(), actor, List.of(
                new Put(new Point(new PathPoint(a, 0, 64, 0))), new Put(new Point(new PathPoint(b, 16, 64, 0))),
                new Put(new EntryRegion(entry, new Position(-2, 63, 1), new Position(3, 67, 25))))), 16))
                .committed().orElseThrow();

            var operation = UUID.randomUUID();
            var connect = new PathCorridorEdit.Connect(link, b, a, PathLink.Direction.BOTH, corridor, envelope, moves,
                List.of(control), List.of(binding.reversed()));
            var connected = receipt(store.edit(new CorridorCommand(head, operation, actor, connect), 16));
            assertEquals(OutcomeKind.APPLIED, connected.kind());
            var canonical = new PathCorridorEdit.Connect(link, a, b, PathLink.Direction.BOTH, corridor, envelope, moves,
                List.of(control), List.of(binding));
            assertEquals(connected, store.outcome(new CorridorCommand(head, operation, actor, canonical)).orElseThrow());

            var before = connected.committed().orElseThrow();
            var midpoint = new UUID(0, 5);
            var split = new PathCorridorEdit.Split(corridor, new ShapeLocation(waypoint, b, 0.5),
                UUID.randomUUID(), UUID.randomUUID(), UUID.randomUUID(), UUID.randomUUID(),
                new Gate(UUID.randomUUID(), midpoint, 1, 2));
            head = receipt(store.edit(new CorridorCommand(before, UUID.randomUUID(), actor, split), 32)).committed().orElseThrow();
            try (var old = store.pin(before); var current = store.current(head)) {
                assertEquals(NavigationRoutingPolicy.AUTHORED_REQUIRED, current.routingPolicy());
                assertEquals(2, old.sections(visible, -1, shapeAllowance).values().size());
                assertTrue(old.links(visible, -1, shapeAllowance).values().isEmpty());
                assertEquals(2, current.sections(visible, -1, shapeAllowance).values().size());
                var moved = (Control) current.authored(Kind.CONTROL, waypoint).orElseThrow();
                assertEquals(split.firstCorridor(), moved.corridorId());
                assertEquals(control.position(), moved.position());
                var retainedBinding = (EntryBinding) current.authored(Kind.ENTRY_BINDING, binding.id()).orElseThrow();
                assertEquals(Direction.REVERSE, retainedBinding.direction());
                assertEquals(new ShapeLocation(waypoint, a, 0.9), retainedBinding.first());
                assertEquals(binding, old.authored(Kind.ENTRY_BINDING, binding.id()).orElseThrow());
                assertThrows(IllegalArgumentException.class, () -> current.orderedControls(ControlCursor.start(before, corridor), PAGE));
            }
        }
    }

    @Test
    void splitMoveAndDeletePreserveHistoricalRoadsAndBrokenApproaches() throws Exception {
        var map = UUID.randomUUID();
        var a = UUID.randomUUID();
        var b = UUID.randomUUID();
        var link = UUID.randomUUID();
        var middle = UUID.randomUUID();
        var first = UUID.randomUUID();
        var second = UUID.randomUUID();
        var target = UUID.randomUUID();
        var region = new PositionRegion(4, 64, 0, 0, 0, 1);

        try (var db = H2SourceDatabase.create(directory, 2)) {
            var store = db.repository();
            var empty = store.createMap(map);
            var initial = receipt(store.edit(new Edit(empty, UUID.randomUUID(), actor,
                List.of(new Put(new Destination(target, DestinationKind.SPAWN, region)))), 16)).committed().orElseThrow();
            var head = apply(store, initial, new CreatePathPoint(a, 0, 64, 0));
            head = apply(store, head, new CreatePathPoint(b, 4, 64, 0));
            head = apply(store, head, new ConnectPathPoints(link, a, b, PathLink.Direction.FORWARD));
            var preSplit = head;
            head = apply(store, head, new SplitPathLink(link, middle, first, second, 2, 64, 0));
            assertEquals(preSplit.ordinal() + 1, head.ordinal());
            try (var split = store.pin(head)) {
                assertEquals(List.of(new PathLink(first, a, middle, PathLink.Direction.FORWARD),
                    new PathLink(second, middle, b, PathLink.Direction.FORWARD)).stream().sorted(java.util.Comparator.comparing(PathLink::id)).toList(),
                    split.links(-1, PAGE).values().stream().sorted(java.util.Comparator.comparing(PathLink::id)).toList());
            }
            var invalidMove = receipt(store.edit(command(head, new MovePathPoint(middle, 4, 64, 0)), 16));
            assertEquals(OutcomeKind.INVALID_EDIT, invalidMove.kind());
            assertEquals(head, store.draftHead(map));
            head = apply(store, head, new MovePathPoint(middle, 3, 64, 0));
            head = apply(store, head, new EditPathBinding(target, EditPathBinding.Mode.ADD, middle));
            head = apply(store, head, new DeletePathPoint(middle));

            try (var deleted = store.pin(head); var original = store.pin(preSplit)) {
                assertTrue(deleted.links(-1, PAGE).values().isEmpty());
                assertTrue(deleted.point(middle).isEmpty());
                assertEquals(Configuration.EXPLICIT, deleted.policy(target).orElseThrow().configuration());
                assertEquals(middle, deleted.approaches(target, -1, PAGE).values().getFirst().pointId());
                assertEquals(List.of(new PathLink(link, a, b, PathLink.Direction.FORWARD)), original.links(-1, PAGE).values());
            }
            head = apply(store, head, new EditPathBinding(target, EditPathBinding.Mode.REMOVE, middle));
            try (var cleared = store.pin(head)) {
                assertTrue(cleared.approaches(target, -1, PAGE).values().isEmpty());
                assertEquals(Configuration.EXPLICIT, cleared.policy(target).orElseThrow().configuration());
            }
            head = apply(store, head, new EditPathBinding(target, EditPathBinding.Mode.ADD, b));
            head = apply(store, head, new EditPathBinding(target, EditPathBinding.Mode.AUTOMATIC, null));
            try (var reset = store.pin(head)) {
                assertTrue(reset.approaches(target, -1, PAGE).values().isEmpty());
                assertEquals(Configuration.UNCONFIGURED, reset.policy(target).orElseThrow().configuration());
            }
        }
    }

    @Test
    void recoveryReturnsTheOriginalReceiptAndRejectsADifferentActorOrPayload() throws Exception {
        PathCommand original;
        PathCommand stale;
        Outcome saved;
        Outcome conflict;
        try (var db = H2SourceDatabase.create(directory, 2)) {
            var store = db.repository();
            var base = store.createMap(UUID.randomUUID());
            var point = UUID.randomUUID();
            original = command(base, new CreatePathPoint(point, 0, 64, 0));
            saved = receipt(store.edit(original, 16));
            stale = command(base, new DeletePathPoint(point));
            conflict = receipt(store.edit(stale, 16));
            assertEquals(OutcomeKind.HEAD_CONFLICT, conflict.kind());
            apply(store, saved.committed().orElseThrow(), new DeletePathPoint(point));
        }

        try (var db = H2SourceDatabase.open(directory, 2)) {
            var store = db.repository();
            assertEquals(saved, store.outcome(original).orElseThrow());
            assertEquals(saved, receipt(store.edit(original, 16)));
            assertEquals(conflict, receipt(store.edit(stale, 16)));
            assertThrows(OperationIdConflict.class, () -> store.outcome(
                new PathCommand(original.expected(), original.operationId(), UUID.randomUUID(), original.action())));
            assertThrows(OperationIdConflict.class, () -> store.edit(
                new PathCommand(original.expected(), original.operationId(), actor, new DeletePathPoint(UUID.randomUUID())), 16));
        }
    }

    @Test
    void departingADestinationLinksOnwardFromOneMarkerPointThatItStillApproves() throws Exception {
        var map = UUID.randomUUID();
        var before = UUID.randomUUID();
        var after = UUID.randomUUID();
        var target = UUID.randomUUID();
        var hub = UUID.randomUUID();
        var region = new PositionRegion(4, 64, 0, 0, 0, 1);

        try (var db = H2SourceDatabase.create(directory, 2)) {
            var store = db.repository();
            var empty = store.createMap(map);
            var head = receipt(store.edit(new Edit(empty, UUID.randomUUID(), actor,
                List.of(new Put(new Destination(target, DestinationKind.HOME, region)))), 16)).committed().orElseThrow();
            head = apply(store, head, new CreatePathPoint(before, 0, 64, 0));
            head = apply(store, head, new CreatePathPoint(after, 8, 64, 0));
            head = apply(store, head, new EditPathBinding(target, EditPathBinding.Mode.ADD, before));
            var departure = UUID.randomUUID();
            head = apply(store, head, new DepartPathDestination(target, hub, departure, after, PathLink.Direction.FORWARD));
            head = apply(store, head, new DepartPathDestination(target, UUID.randomUUID(), UUID.randomUUID(), before,
                PathLink.Direction.BOTH));

            try (var pinned = store.pin(head)) {
                assertEquals(new PathPoint(hub, 4, 64, 0), pinned.point(hub).orElseThrow());
                assertEquals(3, pinned.points(-1, PAGE).values().size());
                var links = pinned.links(-1, PAGE).values();
                assertEquals(2, links.size());
                assertTrue(links.contains(new PathLink(departure, hub, after, PathLink.Direction.FORWARD)));
                assertTrue(links.stream().anyMatch(link -> link.touches(hub) && link.touches(before)
                    && link.direction() == PathLink.Direction.BOTH));
                assertEquals(java.util.Set.of(before, hub), pinned.approaches(target, -1, PAGE).values().stream()
                    .map(Approach::pointId).collect(java.util.stream.Collectors.toSet()));
            }
            var self = receipt(store.edit(command(head, new DepartPathDestination(target, UUID.randomUUID(),
                UUID.randomUUID(), hub, PathLink.Direction.BOTH)), 16));
            assertEquals(OutcomeKind.INVALID_EDIT, self.kind());
        }
    }

    private Revision apply(H2PathSourceRepository store, Revision expected, PathEdit action) {
        return receipt(store.edit(command(expected, action), 16)).committed().orElseThrow();
    }

    private PathCommand command(Revision expected, PathEdit action) {
        return new PathCommand(expected, UUID.randomUUID(), actor, action);
    }

    private static Outcome receipt(Attempt attempt) {
        return assertInstanceOf(Confirmed.class, attempt).outcome();
    }
}
