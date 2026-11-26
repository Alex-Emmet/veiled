package net.methanium.veiled.client.editor.navigation;

import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import net.methanium.veiled.map.authoring.target.EditorTarget;
import net.methanium.veiled.map.authoring.target.EditorTargetKind;
import net.methanium.veiled.map.model.MapKind;
import net.methanium.veiled.map.model.position.PositionAnchor;
import net.methanium.veiled.map.model.position.PositionRegion;
import net.methanium.veiled.map.model.position.PositionTarget;
import net.methanium.veiled.map.persistence.LegacySourceReader;
import net.methanium.veiled.map.persistence.PathSourceRepository.Destination;
import net.methanium.veiled.map.persistence.PathSourceRepository.DestinationKind;
import net.methanium.veiled.map.persistence.PathSourceRepository.LocationPresentation;
import net.methanium.veiled.network.view.cartography.MapEditorRegionView;
import net.methanium.veiled.network.view.cartography.MapEditorView;
import net.minecraft.network.chat.Component;

public final class PathEditorDestinations {
    public record Entry(Destination value, EditorTarget target, Component label) {}

    private PathEditorDestinations() {}

    public static List<Entry> from(MapEditorView view) {
        if (view == null) return List.of();

        String prefix = "destination/" + view.mapId() + "/";
        var entries = new ArrayList<Entry>();
        add(entries, prefix, "day-spawn", DestinationKind.SPAWN, EditorTarget.daySpawn(), view.daySpawn(),
            Component.translatable("screen.veiled.map_editor.day_spawn"));
        for (var location : view.spatial().locations()) {
            UUID id = location.target().objectId();
            if (id == null) id = LegacySourceReader.identity(prefix + "location/" + location.id());
            var value = new Destination(id, DestinationKind.LOCATION, new PositionRegion(location.target().target()),
                Optional.of(new LocationPresentation(location.id(), location.labelKey())));
            entries.add(new Entry(value, null, Component.translatable(location.labelKey())));
        }
        if (view.kind() == MapKind.MATCH) {
            add(entries, prefix, "meeting-area", DestinationKind.MEETING, EditorTarget.meetingArea(), view.meetingArea(),
                Component.translatable("screen.veiled.map_editor.meeting_area"));
            for (var slot : view.slots()) {
                int index = slot.index();
                add(entries, prefix, "home/" + index, DestinationKind.HOME, new EditorTarget(EditorTargetKind.HOUSE, index), slot.house(),
                    Component.translatable("screen.veiled.map_editor.house", index + 1));
            }
            for (int index = 0; index < view.executionPositions().size(); index++) {
                add(entries, prefix, "execution/" + index, DestinationKind.EXECUTION, new EditorTarget(EditorTargetKind.EXECUTION, index),
                    view.executionPositions().get(index), Component.translatable("screen.veiled.map_editor.execution", index + 1));
            }
        }
        return List.copyOf(entries);
    }

    private static void add(List<Entry> entries, String prefix, String key, DestinationKind kind, EditorTarget target,
            MapEditorRegionView region, Component label) {
        if (region == null) return;
        var position = new PositionRegion(new PositionTarget(
            new PositionAnchor(region.x(), region.y(), region.z(), region.yaw(), region.pitch()),
            region.radius(), region.verticalTolerance()));
        var id = region.objectId() == null ? LegacySourceReader.identity(prefix + key) : region.objectId();
        entries.add(new Entry(new Destination(id, kind, position), target, label));
    }
}
