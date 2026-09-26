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
        List<MapEditorIssueView> issues) {

    public MapEditorView {
        slots = List.copyOf(slots);
        executionPositions = List.copyOf(executionPositions);
        issues = List.copyOf(issues);
    }
}
