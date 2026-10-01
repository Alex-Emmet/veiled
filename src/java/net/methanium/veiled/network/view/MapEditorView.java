package net.methanium.veiled.network.view;

import java.util.List;
import java.util.UUID;

public record MapEditorView(
        UUID sessionId,
        long revision,
        String mapId,
        String levelId,
        MapEditorAreaView playArea,
        MapEditorRegionView daySpawn,
        List<MapEditorSlotView> slots,
        List<MapEditorRegionView> executionPositions,
        List<MapEditorIssueView> issues,
        MapEditorRegionView meetingArea,
        boolean dirty,
        boolean canUndo,
        boolean canRedo,
        String selectedMarker) {

    public MapEditorView(UUID sessionId, long revision, String mapId, String levelId,
            MapEditorAreaView playArea, MapEditorRegionView daySpawn, List<MapEditorSlotView> slots,
            List<MapEditorRegionView> executionPositions, List<MapEditorIssueView> issues,
            MapEditorRegionView meetingArea, boolean dirty, boolean canUndo, boolean canRedo) {
        this(sessionId, revision, mapId, levelId, playArea, daySpawn, slots, executionPositions, issues,
            meetingArea, dirty, canUndo, canRedo, "");
    }

    public MapEditorView(UUID sessionId, long revision, String mapId, String levelId,
            MapEditorAreaView playArea, MapEditorRegionView daySpawn, List<MapEditorSlotView> slots,
            List<MapEditorRegionView> executionPositions, List<MapEditorIssueView> issues) {
        this(sessionId, revision, mapId, levelId, playArea, daySpawn, slots, executionPositions, issues,
            null, false, false, false, "");
    }

    public MapEditorView {
        slots = List.copyOf(slots);
        executionPositions = List.copyOf(executionPositions);
        issues = List.copyOf(issues);
    }
}
