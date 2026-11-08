package net.methanium.veiled.network;

import java.util.List;
import java.util.stream.IntStream;

import net.methanium.veiled.map.PlayArea;
import net.methanium.veiled.map.MapDefinition;
import net.methanium.veiled.map.MapEditorStatus;
import net.methanium.veiled.map.PlayerSlot;
import net.methanium.veiled.map.PositionRegion;
import net.methanium.veiled.network.view.MapEditorAreaView;
import net.methanium.veiled.network.view.MapEditorRegionView;
import net.methanium.veiled.network.view.MapEditorSlotView;
import net.methanium.veiled.network.view.MapEditorView;
import net.methanium.veiled.network.view.MapEditorIssueView;

public final class MapEditorViewProjector {
    private MapEditorViewProjector() {}

    public static MapEditorView project(MapEditorStatus status, String levelId) {
        return project(status, levelId, false);
    }
    public static MapEditorView project(MapEditorStatus status, String levelId, boolean unpublishedCartography) {
        MapDefinition map = status.definition();
        List<MapEditorSlotView> slots = IntStream.range(0, map.playerSlots().size())
            .mapToObj(index -> {
                PlayerSlot slot = map.playerSlots().get(index);
                return new MapEditorSlotView(index, region(slot.house()), region(slot.meetingSeat()));
            }).toList();

        return new MapEditorView(status.sessionId(), status.draftRevision(), status.viewRevision(), map.id(), map.displayName(), levelId,
            area(map.playArea()), map.verticalBounds() == null ? null :
                new net.methanium.veiled.network.view.MapEditorVerticalBoundsView(map.verticalBounds().minY(), map.verticalBounds().maxY()),
            region(map.daySpawn()), slots,
            map.executionPositions().stream().map(MapEditorViewProjector::region).toList(),
            status.validation().issues().stream().map(issue ->
                new MapEditorIssueView(issue.severity(), issue.code(), issue.path(), issue.arguments(),
                    issue.code().startsWith("map.acoustic.") ? "acoustics" : issue.code().startsWith("map.navigation.") ? "navigation" :
                    issue.code().startsWith("cartography.") ? "cartography" : issue.code().startsWith("map.world.") ? "world" : issue.code().startsWith("map.position.") ? "geometry" : "definition",
                    EditorTargetProjection.fromValidationPath(issue.path()), issue.location(),
                    net.methanium.veiled.map.cartography.CartographyIssueTarget.resolve(map.cartography(), issue.path()))).toList(),
            region(map.meetingArea()), status.dirty(), status.canUndo(), status.canRedo(),
             map.kind() == net.methanium.veiled.map.MapKind.LOBBY ? java.util.Map.of()
                 : net.methanium.veiled.config.GameSettingCatalog.all().stream().collect(
                 java.util.stream.Collectors.toMap(net.methanium.veiled.config.GameSettingDefinition::id,
                      key -> key.inputValue(key.configuredValue(map.gameDefaults())))),
            status.editorNames(), status.saving(), status.undoAuthor(), map.cartography() == null
                ? net.methanium.veiled.network.view.CartographyEditorSummary.unavailable()
                : new net.methanium.veiled.network.view.CartographyEditorSummary(true, map.cartography().basePageId(),
                    map.cartography().pages().stream().map(page -> new net.methanium.veiled.network.view.MapPageSummary(page.id(), page.displayName())).toList(),
                    status.cartographyRevision(), unpublishedCartography, status.canUndoCartography(), status.canRedoCartography()), map.kind(), map.spatial(), map.panorama());
    }

    private static MapEditorRegionView region(PositionRegion value) {
        if (value == null) return null;
        return new MapEditorRegionView(value.x(), value.y(), value.z(), value.radius(), value.yaw(), value.pitch(), value.target().verticalTolerance());
    }

    private static MapEditorAreaView area(PlayArea value) {
        if (value == null) return null;
        return new MapEditorAreaView(value);
    }
}
