package net.methanium.veiled.client.editor.navigation;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.junit.jupiter.api.Assertions.assertThrows;

import java.util.List;
import java.util.UUID;
import net.methanium.veiled.map.model.position.PositionRegion;
import net.methanium.veiled.map.navigation.CompiledPathPreview.Piece;
import net.methanium.veiled.map.navigation.DestinationKey;
import net.methanium.veiled.map.navigation.PathDestinationBinding;
import net.methanium.veiled.map.persistence.PathSourceRepository.Destination;
import net.methanium.veiled.map.persistence.PathSourceRepository.DestinationKind;
import net.methanium.veiled.infrastructure.navigation.graph.TraversalType;
import net.methanium.veiled.map.navigation.PathLink;
import net.methanium.veiled.map.navigation.PathNetworkDefinition;
import net.methanium.veiled.map.navigation.PathPoint;
import net.minecraft.world.phys.Vec3;
import org.junit.jupiter.api.Test;

class PathEditorPickerTest {
    @Test
    void pointedEndpointWinsOverItsIncidentLink() {
        var point = new PathPoint(UUID.randomUUID(), 0, 0, 4);
        var end = new PathPoint(UUID.randomUUID(), 0.1, 0, 2);
        var link = new PathLink(UUID.randomUUID(), point.id(), end.id(), PathLink.Direction.BOTH);
        var geometry = geometry(point, end, link);

        var hit = PathEditorPicker.pickHandle(geometry, null, ray(0.12), location -> true);
        assertEquals(new PathEditorHit.Point(point.id()), hit);
    }

    @Test
    void occludedLineCannotBePickedAndElevationMatters() {
        var from = new PathPoint(UUID.randomUUID(), -3, 0, 4);
        var to = new PathPoint(UUID.randomUUID(), 3, 0, 4);
        var link = new PathLink(UUID.randomUUID(), from.id(), to.id(), PathLink.Direction.BOTH);
        var geometry = geometry(from, to, link);

        assertEquals(new PathEditorHit.Link(link.id()), PathEditorPicker.pickHandle(geometry, null, ray(0.12), location -> true));
        assertInstanceOf(PathEditorHit.Miss.class, PathEditorPicker.pickHandle(geometry, null, ray(0.12), location -> false));
        assertInstanceOf(PathEditorHit.Miss.class, PathEditorPicker.pickHandle(geometry, null, ray(3.12), location -> true));
    }

    @Test
    void compiledBendIsPickedByItsSourceLinkInsteadOfTheChord() {
        var from = new PathPoint(UUID.randomUUID(), 2, 0, 4);
        var to = new PathPoint(UUID.randomUUID(), 2, 0, 8);
        var link = new PathLink(UUID.randomUUID(), from.id(), to.id(), PathLink.Direction.FORWARD);
        var paths = new PathNetworkDefinition(List.of(from, to), List.of(link));
        var first = new Piece(link.id(), from.id(), 0, 2, TraversalType.WALK.id(),
            List.of(new Vec3(2, 0, 4), new Vec3(-2, 0, 6)), List.of());
        var second = new Piece(link.id(), from.id(), 1, 2, TraversalType.WALK.id(),
            List.of(new Vec3(-2, 0, 6), new Vec3(2, 0, 8)), List.of());
        var geometry = new PathEditorGeometry(paths);
        var pageA = geometry.compiledPage(List.of(first), false);
        var pageB = geometry.compiledPage(List.of(second), false);

        assertInstanceOf(PathEditorHit.Miss.class, PathEditorPicker.pickHandle(geometry, null, ray(.12), position -> true));
        assertEquals(new PathEditorHit.Link(link.id()), PathEditorPicker.pickHandle(geometry, (fromRay, toRay, width, visit) -> {
            pageA.query(fromRay, toRay, width, visit);
            pageB.query(fromRay, toRay, width, visit);
        }, ray(.12), position -> true));
    }

    @Test
    void compiledApproachPicksTheAuthoredRelationshipAtAnOffCenterEndpoint() {
        var point = new PathPoint(UUID.randomUUID(), 2, 0, 2);
        var region = new PositionRegion(2, 0, 4, 0, 0, 2);
        var object = new Destination(UUID.randomUUID(), DestinationKind.MEETING, region);
        var key = DestinationKey.of(region);
        var binding = new PathDestinationBinding(key, List.of(point.id()), object.id());
        var paths = new PathNetworkDefinition(List.of(point), List.of(), List.of(binding));
        var geometry = new PathEditorGeometry(paths).withDestinations(paths, List.of(object), false);
        var start = new Vec3(point.x(), point.y(), point.z());
        var terminal = new Piece(null, key, point.id(), 0, 1, TraversalType.WALK.id(),
            List.of(start, new Vec3(.03, 0, 4)), List.of());
        var compiled = geometry.compiledPage(List.of(terminal), false);

        assertInstanceOf(PathEditorHit.Miss.class, PathEditorPicker.pickHandle(geometry, null, ray(.03), position -> true));
        assertEquals(new PathEditorHit.Approach(object.id(), point.id()), PathEditorPicker.pickHandle(
            geometry, compiled::query, ray(.03), position -> true));
        var above = new Piece(null, key, point.id(), 0, 1, TraversalType.WALK.id(),
            List.of(start, new Vec3(.03, 4, 4)), List.of());
        assertThrows(IllegalArgumentException.class, () -> geometry.compiledPage(List.of(above), false));
    }

    @Test
    void compiledApproachesPickDistinctObjectsAtTheSameRegion() {
        var first = new PathPoint(new UUID(0, 1), -1, 0, 2);
        var second = new PathPoint(new UUID(0, 2), 1, 0, 2);
        var region = new PositionRegion(0, 0, 5, 0, 0, 2);
        var firstTarget = new PositionRegion(region.target(), new UUID(0, 3));
        var secondTarget = new PositionRegion(region.target(), new UUID(0, 4));
        var paths = new PathNetworkDefinition(List.of(first, second), List.of(), List.of(
            new PathDestinationBinding(DestinationKey.of(region), List.of(first.id()), firstTarget.objectId()),
            new PathDestinationBinding(DestinationKey.of(region), List.of(second.id()), secondTarget.objectId())));
        var geometry = new PathEditorGeometry(paths).withDestinations(paths, List.of(
            new Destination(firstTarget.objectId(), DestinationKind.SPAWN, region),
            new Destination(secondTarget.objectId(), DestinationKind.MEETING, region)), false);
        var compiled = geometry.compiledPage(List.of(
            new Piece(null, DestinationKey.authored(firstTarget), firstTarget.objectId(), first.id(), 0, 1,
                TraversalType.WALK.id(), List.of(new Vec3(-1, 0, 2), new Vec3(-1, 0, 5)), List.of()),
            new Piece(null, DestinationKey.authored(secondTarget), secondTarget.objectId(), second.id(), 0, 1,
                TraversalType.WALK.id(), List.of(new Vec3(1, 0, 2), new Vec3(1, 0, 5)), List.of())), false);

        var left = new PathEditorPicker.Ray(new Vec3(-1, .03, 3), new Vec3(0, 0, 1), .025);
        var right = new PathEditorPicker.Ray(new Vec3(1, .03, 3), new Vec3(0, 0, 1), .025);
        assertEquals(new PathEditorHit.Approach(firstTarget.objectId(), first.id()),
            PathEditorPicker.pickHandle(geometry, compiled::query, left, position -> true));
        assertEquals(new PathEditorHit.Approach(secondTarget.objectId(), second.id()),
            PathEditorPicker.pickHandle(geometry, compiled::query, right, position -> true));
    }

    @Test
    void windowedPreviewPicksACrossingWithoutItsSourceEndpoints() {
        var link = UUID.randomUUID();
        var crossing = new Piece(link, UUID.randomUUID(), 1, 3, TraversalType.WALK.id(),
            List.of(new Vec3(-2, 0, 4), new Vec3(2, 0, 4)), List.of());
        var geometry = new PathEditorGeometry(PathNetworkDefinition.EMPTY);
        var compiled = geometry.compiledPage(List.of(crossing), true);

        assertEquals(new PathEditorHit.Link(link), PathEditorPicker.pickHandle(geometry, compiled::query, ray(.12), position -> true));
        assertThrows(IllegalArgumentException.class, () -> geometry.compiledPage(List.of(crossing), false));
    }

    private static PathEditorPicker.Ray ray(double height) {
        return new PathEditorPicker.Ray(new Vec3(0, height, 0), new Vec3(0, 0, 1), .025);
    }

    private static PathEditorGeometry geometry(PathPoint first, PathPoint second, PathLink link) {
        return new PathEditorGeometry(new PathNetworkDefinition(List.of(first, second), List.of(link)));
    }
}
