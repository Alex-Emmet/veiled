package net.methanium.veiled.network.receiver.mapeditor;

import java.util.List;
import java.util.stream.IntStream;
import net.methanium.veiled.map.authoring.MapEditorStatus;
import net.methanium.veiled.map.model.MapDefinition;
import net.methanium.veiled.map.model.position.PlayerSlot;
import net.methanium.veiled.map.model.position.PositionRegion;
import net.methanium.veiled.network.view.cartography.MapEditorAreaView;
import net.methanium.veiled.network.view.cartography.MapEditorIssueView;
import net.methanium.veiled.network.view.cartography.MapEditorRegionView;
import net.methanium.veiled.network.view.cartography.MapEditorSlotView;
import net.methanium.veiled.network.view.cartography.MapEditorView;
import net.methanium.veiled.network.view.cartography.PathSourceRef;

public final class MapEditorViewProjector {
    private MapEditorViewProjector() {}

    public static MapEditorView project(MapEditorStatus status, String levelId) {
        return project(status, levelId, false);
    }
    public static MapEditorView project(MapEditorStatus status, String levelId, boolean unpublishedCartography) {
        MapDefinition map = status.definition();
        var nativeSource = status.nativeSource();
        var publishedSource = status.publishedSource();
        var paths = nativeSource == null ? new PathSourceRef(status.pathSourceRevision(), map.paths())
            : new PathSourceRef(status.pathSourceRevision(), 0, 0, 0, nativeSource.ordinal(),
                publishedSource != null && nativeSource.mapId().equals(publishedSource.mapId()) ? publishedSource.ordinal() : -1);
        List<MapEditorSlotView> slots = IntStream.range(0, map.playerSlots().size())
            .mapToObj(index -> {
                PlayerSlot slot = map.playerSlots().get(index);
                return new MapEditorSlotView(index, region(slot.house()), region(slot.meetingSeat()));
            }).toList();

        return new MapEditorView(status.sessionId(), status.draftRevision(), status.viewRevision(), map.id(), map.displayName(), levelId,
            area(map), map.verticalBounds() == null ? null :
                new net.methanium.veiled.network.view.cartography.MapEditorVerticalBoundsView(map.verticalBounds().minY(), map.verticalBounds().maxY()),
            region(map.daySpawn()), slots,
            map.executionPositions().stream().map(MapEditorViewProjector::region).toList(),
            status.validation().issues().stream().map(issue ->
                new MapEditorIssueView(issue.severity(), issue.code(), issue.path(), issue.arguments(),
                    issue.code().startsWith("map.acoustic.") ? "acoustics" : issue.code().startsWith("map.navigation.") || issue.pathSubject() != null ? "navigation" :
                    issue.code().startsWith("cartography.") ? "cartography" : issue.code().startsWith("map.world.") ? "world" : issue.code().startsWith("map.position.") ? "geometry" : "definition",
                    net.methanium.veiled.map.authoring.target.EditorTargetProjection.fromValidationPath(issue.path()), issue.location(),
                    net.methanium.veiled.map.cartography.editing.CartographyIssueTarget.resolve(map.cartography(), issue.path()), issue.pathSubject())).toList(),
            region(map.meetingArea()), status.dirty(), status.canUndo(), status.canRedo(),
             map.kind() == net.methanium.veiled.map.model.MapKind.LOBBY ? java.util.Map.of()
                 : net.methanium.veiled.config.settings.GameSettingCatalog.all().stream().collect(
                 java.util.stream.Collectors.toMap(net.methanium.veiled.config.settings.GameSettingDefinition::id,
                      key -> key.inputValue(key.configuredValue(map.gameDefaults())))),
            status.editorNames(), status.saving(), status.undoAuthor(), map.cartography() == null
                ? net.methanium.veiled.network.view.cartography.CartographyEditorSummary.unavailable()
                : new net.methanium.veiled.network.view.cartography.CartographyEditorSummary(true, map.cartography().basePageId(),
                    map.cartography().pages().size(),
                    status.cartographyRevision(), unpublishedCartography, status.canUndoCartography(), status.canRedoCartography()), map.kind(), map.spatial(), map.panorama(), status.evidence(), status.saveProgress(),
            paths);
    }

    private static MapEditorRegionView region(PositionRegion value) {
        if (value == null) return null;
        return new MapEditorRegionView(value.x(), value.y(), value.z(), value.radius(), value.yaw(), value.pitch(), value.target().verticalTolerance(), value.objectId());
    }

    private static MapEditorAreaView area(MapDefinition map) {
        if (map.playArea() == null) return null;
        return new MapEditorAreaView(map.playArea(), map.boundaryContract());
    }
}
