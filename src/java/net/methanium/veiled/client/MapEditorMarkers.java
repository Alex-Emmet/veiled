package net.methanium.veiled.client;

import java.util.ArrayList;
import java.util.List;
import net.methanium.veiled.network.view.MapEditorRegionView;
import net.methanium.veiled.network.view.MapEditorView;
import net.methanium.veiled.map.EditorTarget;
import net.methanium.veiled.map.EditorTargetKind;
import net.minecraft.client.Minecraft;

public final class MapEditorMarkers {
    public record Marker(String label, EditorTarget target, String overlay, EditorMarkerKind kind, MapEditorRegionView region) {
        public String path() { return target.validationPath(); }
    }

    private MapEditorMarkers() {}

    static boolean visible(Minecraft minecraft, MapEditorRegionView region) {
        if (region == null || minecraft.player == null) return false;
        double distance = minecraft.options.renderDistance().get() * 16.0;
        double dx = region.x() - minecraft.player.getX();
        double dz = region.z() - minecraft.player.getZ();
        return dx * dx + dz * dz <= distance * distance;
    }

    public static List<Marker> markers(MapEditorView view) {
        List<Marker> markers = new ArrayList<>();
        add(markers, "Day", EditorTarget.daySpawn(), "day", EditorMarkerKind.DAY, view.daySpawn());
        add(markers, "Meeting", EditorTarget.meetingArea(), "meeting", EditorMarkerKind.MEETING, view.meetingArea());
        for (var slot : view.slots()) {
            add(markers, "H" + slot.index(), new EditorTarget(EditorTargetKind.HOUSE, slot.index()), "houses", EditorMarkerKind.HOUSE, slot.house());
            add(markers, "S" + slot.index(), new EditorTarget(EditorTargetKind.SEAT, slot.index()), "seats", EditorMarkerKind.SEAT, slot.seat());
        }
        for (int i = 0; i < view.executionPositions().size(); i++) {
            add(markers, "E" + i, new EditorTarget(EditorTargetKind.EXECUTION, i), "execution", EditorMarkerKind.EXECUTION, view.executionPositions().get(i));
        }
        return List.copyOf(markers);
    }

    private static void add(List<Marker> markers, String label, EditorTarget target, String overlay,
            EditorMarkerKind kind, MapEditorRegionView region) {
        if (region != null) markers.add(new Marker(label, target, overlay, kind, region));
    }

    public static Marker focused(Minecraft minecraft, MapEditorView view) {
        if (minecraft.player == null) return null;
        Marker nearest = null;
        Marker aimed = null;
        double distance = 12 * 12;
        double aimDistance = 48;
        var eye = minecraft.player.getEyePosition();
        var direction = minecraft.player.getLookAngle();
        for (Marker marker : markers(view)) {
            if (!ClientMapEditorState.overlay(marker.overlay())) continue;
            var region = marker.region();
            double candidate = minecraft.player.distanceToSqr(region.x(), region.y(), region.z());
            if (candidate < distance) {
                distance = candidate;
                nearest = marker;
            }
            var offset = new net.minecraft.world.phys.Vec3(region.x(), region.y() + 0.35, region.z()).subtract(eye);
            double along = offset.dot(direction);
            double perpendicular = offset.lengthSqr() - along * along;
            if (along > 0 && along < aimDistance && perpendicular < 0.8 * 0.8) {
                aimed = marker;
                aimDistance = along;
            }
        }
        if (aimed != null) return aimed;
        if (nearest != null) return nearest;
        return markers(view).stream().filter(marker -> marker.target().equals(ClientMapEditorState.selectedTarget())).findFirst().orElse(null);
    }
}
