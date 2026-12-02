package net.methanium.veiled.client.screen.cartography.support;

import net.methanium.veiled.client.screen.*;

import net.methanium.veiled.map.cartography.model.*;

import java.util.ArrayList;
import java.util.List;
import net.methanium.veiled.map.authoring.target.EditorTarget;
import net.methanium.veiled.map.cartography.model.MapPoint;
import net.methanium.veiled.network.view.cartography.MapEditorRegionView;
import net.methanium.veiled.network.view.cartography.MapEditorView;

public record CartographyReferenceMarker(EditorTarget target, MapPoint position, String label, Kind kind, double radius) {
    public enum Kind { DAY_SPAWN, HOUSE, MEETING_SEAT, EXECUTION, MEETING_AREA }

    public static List<CartographyReferenceMarker> from(MapEditorView view) {
        var markers = new ArrayList<CartographyReferenceMarker>();
        add(markers, EditorTarget.daySpawn(), view.daySpawn(), "screen.veiled.map_editor.day_spawn", Kind.DAY_SPAWN);
        for (var slot : view.slots()) {
            add(markers, new EditorTarget(net.methanium.veiled.map.authoring.target.EditorTargetKind.HOUSE, slot.index()), slot.house(),
                "screen.veiled.map_editor.house", Kind.HOUSE, slot.index() + 1);
            add(markers, new EditorTarget(net.methanium.veiled.map.authoring.target.EditorTargetKind.SEAT, slot.index()), slot.seat(),
                "screen.veiled.map_editor.seat", Kind.MEETING_SEAT, slot.index() + 1);
        }
        for (int i = 0; i < view.executionPositions().size(); i++)
            add(markers, new EditorTarget(net.methanium.veiled.map.authoring.target.EditorTargetKind.EXECUTION, i), view.executionPositions().get(i),
                "screen.veiled.map_editor.execution", Kind.EXECUTION, i + 1);
        add(markers, EditorTarget.meetingArea(), view.meetingArea(), "screen.veiled.map_editor.meeting_area", Kind.MEETING_AREA);
        return List.copyOf(markers);
    }

    private static void add(List<CartographyReferenceMarker> markers, EditorTarget target, MapEditorRegionView region,
            String label, Kind kind, Object... args) {
        if (region != null) markers.add(new CartographyReferenceMarker(target, new MapPoint(region.x(), region.z()),
            net.minecraft.network.chat.Component.translatable(label, args).getString(), kind, region.radius()));
    }
}
