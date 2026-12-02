package net.methanium.veiled.client.editor;

import net.methanium.veiled.client.*;

import java.util.ArrayList;
import java.util.List;
import net.methanium.veiled.network.view.cartography.MapEditorRegionView;
import net.methanium.veiled.network.view.cartography.MapEditorView;
import net.methanium.veiled.map.authoring.target.EditorTarget;
import net.methanium.veiled.map.authoring.target.EditorTargetKind;
import net.minecraft.client.Minecraft;
import net.minecraft.network.chat.Component;

public final class MapEditorMarkers {
    private static MapEditorView cachedView;
    private static List<Marker> cachedMarkers = List.of();
    public record Marker(Component label, EditorTarget target, String overlay, EditorMarkerKind kind, MapEditorRegionView region) {
        public String path() { return target.validationPath(); }
    }

    private MapEditorMarkers() {}

    static boolean visible(Minecraft minecraft, MapEditorRegionView region) {
        return region != null && minecraft.player != null;
    }

    public static List<Marker> markers(MapEditorView view) {
        if (view == cachedView) return cachedMarkers;
        List<Marker> markers = new ArrayList<>();
        add(markers, EditorTarget.daySpawn(), "day", EditorMarkerKind.DAY, view.daySpawn());
        add(markers, EditorTarget.meetingArea(), "meeting", EditorMarkerKind.MEETING, view.meetingArea());
        for (var slot : view.slots()) {
            add(markers, new EditorTarget(EditorTargetKind.HOUSE, slot.index()), "houses", EditorMarkerKind.HOUSE, slot.house());
            add(markers, new EditorTarget(EditorTargetKind.SEAT, slot.index()), "seats", EditorMarkerKind.SEAT, slot.seat());
        }
        for (int i = 0; i < view.executionPositions().size(); i++) {
            add(markers, new EditorTarget(EditorTargetKind.EXECUTION, i), "execution", EditorMarkerKind.EXECUTION, view.executionPositions().get(i));
        }
        cachedMarkers = List.copyOf(markers);
        cachedView = view;
        return cachedMarkers;
    }

    private static void add(List<Marker> markers, EditorTarget target, String overlay,
            EditorMarkerKind kind, MapEditorRegionView region) {
        if (region != null) markers.add(new Marker(MapEditorTargetText.label(target), target, overlay, kind, region));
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
