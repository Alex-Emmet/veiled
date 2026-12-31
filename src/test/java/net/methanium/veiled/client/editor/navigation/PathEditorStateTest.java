package net.methanium.veiled.client.editor.navigation;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.junit.jupiter.api.Assertions.assertNull;

import java.util.List;
import java.util.UUID;
import net.methanium.veiled.client.editor.EditorOperationTracker;
import net.methanium.veiled.map.authoring.MapEditorAction;
import net.methanium.veiled.map.navigation.PathLink;
import net.methanium.veiled.network.payload.cartography.CartographyEditorAckPayload;
import net.methanium.veiled.network.view.cartography.MapEditorView;
import net.minecraft.world.phys.Vec3;
import org.junit.jupiter.api.Test;

class PathEditorStateTest {
    @Test
    void creatingTerrainPointsKeepsTheSourceAndConnectionsWaitForAcceptance() {
        var tool = new PathEditorState();
        tool.setEnabled(true);
        var a = UUID.randomUUID();
        var b = UUID.randomUUID();

        assertNull(click(tool, new PathEditorHit.Point(a), true, false));
        assertEquals(new PathEditorHit.Point(a), tool.source());
        var create = assertInstanceOf(MapEditorAction.CreatePathPoint.class,
            click(tool, new PathEditorHit.Terrain(new Vec3(1.25, 8.5, -3.75), true), true, false));
        assertEquals(8.5, create.y());
        assertEquals(new PathEditorHit.Point(a), tool.source());
        var command = assertInstanceOf(MapEditorAction.ConnectPathPoints.class,
            click(tool, new PathEditorHit.Point(b), true, false));
        assertEquals(a, command.fromId());
        assertEquals(b, command.toId());
        assertEquals(PathLink.Direction.BOTH, command.direction());
        assertEquals(new PathEditorHit.Point(a), tool.source());
        assertNull(click(tool, new PathEditorHit.Point(b), false, true));

        tool.accepted(command, tool.generation());
        assertNull(tool.source());
    }

    @Test
    void oneWayLinkStartsAtTheFirstSelectedPoint() {
        var tool = new PathEditorState();
        tool.setEnabled(true);
        var first = UUID.randomUUID();
        var second = UUID.randomUUID();
        click(tool, new PathEditorHit.Point(second), true, false);

        tool.setDirection(PathLink.Direction.FORWARD);
        assertNull(tool.source());
        assertNull(click(tool, new PathEditorHit.Point(first), true, false));
        var link = assertInstanceOf(MapEditorAction.ConnectPathPoints.class,
            click(tool, new PathEditorHit.Point(second), true, false));
        assertEquals(first, link.fromId());
        assertEquals(second, link.toId());
        assertEquals(PathLink.Direction.FORWARD, link.direction());
    }

    @Test
    void deletingASelectedSourceAnUpdateAndOldAcksRespectTheCurrentGeneration() {
        var tool = new PathEditorState();
        var a = UUID.randomUUID();
        var b = UUID.randomUUID();
        tool.setEnabled(true);
        click(tool, new PathEditorHit.Point(a), true, false);
        long previousGeneration = tool.generation();

        var connect = click(tool, new PathEditorHit.Point(b), true, false);
        tool.reconcile(a::equals, id -> false, id -> false);
        assertEquals(new PathEditorHit.Point(a), tool.source());
        tool.reconcile(b::equals, id -> false, id -> false);
        assertNull(tool.source());
        click(tool, new PathEditorHit.Point(b), true, false);
        tool.accepted(connect, previousGeneration);
        assertEquals(new PathEditorHit.Point(b), tool.source());

        assertEquals(new MapEditorAction.DeletePathPoint(b), click(tool, new PathEditorHit.Point(b), false, false));
        click(tool, new PathEditorHit.Miss(), false, false);
        assertNull(tool.source());
    }

    @Test
    void sharedDeletionConsumesAStaleClickUntilADifferentHitIsRendered() {
        var tool = new PathEditorState();
        tool.setEnabled(true);
        tool.renderHit(new PathEditorHit.Point(UUID.randomUUID()));
        tool.reconcile(point -> false, link -> false, id -> false);

        assertNull(tool.click(true, false, id -> null));
        tool.renderHit(new PathEditorHit.Terrain(new Vec3(2, 7, 3), true));
        assertInstanceOf(MapEditorAction.CreatePathPoint.class, tool.click(true, false, id -> null));
    }

    @Test
    void moveAndSplitWaitForPlacementAndOldAcknowledgementsLeaveNewGesturesAlone() {
        var tool = new PathEditorState();
        var point = UUID.randomUUID();
        var link = UUID.randomUUID();
        var feet = new Vec3(2, 7, 3);
        tool.setEnabled(true);
        tool.setMode(PathEditorTool.Mode.MOVE);
        assertNull(click(tool, new PathEditorHit.Point(point), true, false));
        assertNull(click(tool, new PathEditorHit.Terrain(feet, false), true, false));
        var move = click(tool, new PathEditorHit.Terrain(feet, true), true, false);
        assertEquals(new MapEditorAction.MovePathPoint(point, 2, 7, 3), move);
        long moveGeneration = tool.generation();

        tool.setMode(PathEditorTool.Mode.SPLIT);
        assertNull(click(tool, new PathEditorHit.Link(link), true, false));
        tool.accepted(move, moveGeneration);
        var split = assertInstanceOf(MapEditorAction.SplitPathLink.class,
            click(tool, new PathEditorHit.Terrain(feet, true), true, false));
        assertEquals(link, split.linkId());
        tool.accepted(split, tool.generation());
        assertNull(tool.editHint());
    }

    @Test
    void preferenceClicksRaiseALinkAndWrapBackToNormal() {
        var tool = new PathEditorState();
        tool.setEnabled(true);
        tool.setMode(PathEditorTool.Mode.PREFERENCE);
        var id = UUID.randomUUID();

        for (var current : PathLink.Preference.values()) {
            var link = new PathLink(id, UUID.randomUUID(), UUID.randomUUID(), PathLink.Direction.FORWARD, current);
            tool.renderHit(new PathEditorHit.Link(id));
            assertEquals(new MapEditorAction.SetPathLinkPreference(id, current.next()),
                tool.click(true, false, ignored -> link));
        }
        assertEquals(PathLink.Preference.NORMAL, PathLink.Preference.STRONG.next());
    }

    @Test
    void aPointThenADestinationApprovesAnInboundApproach() {
        var tool = new PathEditorState();
        tool.setEnabled(true);
        var point = new PathEditorHit.Point(UUID.randomUUID());
        var destination = new PathEditorHit.Destination(UUID.randomUUID());
        var expected = new MapEditorAction.EditPathBinding(destination.id(), MapEditorAction.EditPathBinding.Mode.ADD, point.id());

        assertNull(click(tool, point, true, false));
        assertEquals(expected, click(tool, destination, true, false));
        tool.accepted(expected, tool.generation());
        assertNull(tool.source());
    }

    @Test
    void aDestinationThenAPointDepartsThroughTheDestinationInTheChosenDirection() {
        var tool = new PathEditorState();
        tool.setEnabled(true);
        var point = new PathEditorHit.Point(UUID.randomUUID());
        var destination = new PathEditorHit.Destination(UUID.randomUUID());
        var other = new PathEditorHit.Destination(UUID.randomUUID());

        assertNull(click(tool, destination, true, false));
        assertNull(click(tool, other, true, false));
        assertEquals(destination, tool.source());
        var departure = assertInstanceOf(MapEditorAction.DepartPathDestination.class, click(tool, point, true, false));
        assertEquals(destination.id(), departure.destinationId());
        assertEquals(point.id(), departure.toId());
        assertEquals(PathLink.Direction.BOTH, departure.direction());
        tool.accepted(departure, tool.generation());
        assertNull(tool.source());

        tool.setDirection(PathLink.Direction.FORWARD);
        click(tool, destination, true, false);
        var oneWay = assertInstanceOf(MapEditorAction.DepartPathDestination.class, click(tool, point, true, false));
        assertEquals(PathLink.Direction.FORWARD, oneWay.direction());
    }

    @Test
    void onlyAnExplicitApproachCanBeRemovedByRightClick() {
        var tool = new PathEditorState();
        tool.setEnabled(true);
        var destination = UUID.randomUUID();
        var point = UUID.randomUUID();

        assertNull(click(tool, new PathEditorHit.Destination(destination), false, false));
        assertNull(click(tool, new PathEditorHit.Approach(destination, point, false), false, false));
        assertEquals(new MapEditorAction.EditPathBinding(destination, MapEditorAction.EditPathBinding.Mode.REMOVE, point),
            click(tool, new PathEditorHit.Approach(destination, point), false, false));
    }

    @Test
    void acceptedOperationWaitsForCompatibleAuthoritativeView() {
        var tracker = new EditorOperationTracker();
        var session = UUID.randomUUID();
        var id = UUID.randomUUID();
        var ticket = tracker.track(session, id, 4);
        tracker.acknowledge(new CartographyEditorAckPayload(session, id, 4, 5, true));

        assertEquals(EditorOperationTracker.Status.PENDING, tracker.status(ticket, view(session, 4), v -> true));
        assertEquals(EditorOperationTracker.Status.PENDING, tracker.status(ticket, view(UUID.randomUUID(), 9), v -> true));
        assertEquals(EditorOperationTracker.Status.ACCEPTED, tracker.status(ticket, view(session, 5), v -> true));
    }

    private static MapEditorAction click(PathEditorState tool, PathEditorHit hit, boolean attack, boolean pending) {
        tool.renderHit(hit);
        return tool.click(attack, pending, id -> null);
    }

    private static MapEditorView view(UUID session, long revision) {
        return new MapEditorView(session, revision, "map", "level", null, null, List.of(), List.of(), List.of());
    }
}
