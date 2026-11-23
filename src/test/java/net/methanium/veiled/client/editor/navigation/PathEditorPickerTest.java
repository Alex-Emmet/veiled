package net.methanium.veiled.client.editor.navigation;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;

import java.util.List;
import java.util.UUID;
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

        var hit = PathEditorPicker.pickHandle(geometry, ray(0.12), location -> true);
        assertEquals(new PathEditorHit.Point(point.id()), hit);
    }

    @Test
    void occludedLineCannotBePickedAndElevationMatters() {
        var from = new PathPoint(UUID.randomUUID(), -3, 0, 4);
        var to = new PathPoint(UUID.randomUUID(), 3, 0, 4);
        var link = new PathLink(UUID.randomUUID(), from.id(), to.id(), PathLink.Direction.BOTH);
        var geometry = geometry(from, to, link);

        assertEquals(new PathEditorHit.Link(link.id()), PathEditorPicker.pickHandle(geometry, ray(0.12), location -> true));
        assertInstanceOf(PathEditorHit.Miss.class, PathEditorPicker.pickHandle(geometry, ray(0.12), location -> false));
        assertInstanceOf(PathEditorHit.Miss.class, PathEditorPicker.pickHandle(geometry, ray(3.12), location -> true));
    }

    private static PathEditorPicker.Ray ray(double height) {
        return new PathEditorPicker.Ray(new Vec3(0, height, 0), new Vec3(0, 0, 1), .025);
    }

    private static PathEditorGeometry geometry(PathPoint first, PathPoint second, PathLink link) {
        return new PathEditorGeometry(new PathNetworkDefinition(List.of(first, second), List.of(link)));
    }
}
