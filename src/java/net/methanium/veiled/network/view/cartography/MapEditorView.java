package net.methanium.veiled.network.view.cartography;

import net.methanium.veiled.network.view.gameplay.*;
import net.methanium.veiled.network.view.gameplay.publicview.*;
import net.methanium.veiled.network.view.gameplay.participant.*;
import net.methanium.veiled.network.view.setup.settings.*;
import net.methanium.veiled.network.view.setup.roster.*;
import net.methanium.veiled.network.view.setup.room.*;
import net.methanium.veiled.network.view.cartography.*;
import net.methanium.veiled.network.view.reference.*;
import net.methanium.veiled.network.view.recap.*;


import java.util.List;
import java.util.Map;
import java.util.UUID;

public record MapEditorView(UUID sessionId, long draftRevision, long viewRevision,
        String mapId, String displayName, String levelId, MapEditorAreaView playArea,
        MapEditorVerticalBoundsView verticalBounds, MapEditorRegionView daySpawn,
        List<MapEditorSlotView> slots, List<MapEditorRegionView> executionPositions,
        List<MapEditorIssueView> issues, MapEditorRegionView meetingArea,
        boolean dirty, boolean canUndo, boolean canRedo, Map<String, String> gameDefaults,
        List<String> editorNames, boolean saving, String undoAuthor, CartographyEditorSummary cartography,
        net.methanium.veiled.map.model.MapKind kind, net.methanium.veiled.map.spatial.SpatialMetadata spatial,
        net.methanium.veiled.hosting.catalogue.release.MapPanoramaRef panorama,
        net.methanium.veiled.map.authoring.diagnostic.EditorValidationEvidence evidence,
        net.methanium.veiled.map.authoring.progress.EditorSaveProgress saveProgress,
        PathSourceRef pathSource) {
    public MapEditorView(UUID sessionId, long revision, String mapId, String levelId,
            MapEditorAreaView playArea, MapEditorRegionView daySpawn, List<MapEditorSlotView> slots,
            List<MapEditorRegionView> executionPositions, List<MapEditorIssueView> issues,
            MapEditorRegionView meetingArea, boolean dirty, boolean canUndo, boolean canRedo) {
        this(sessionId, revision, revision, mapId, levelId, playArea, daySpawn, slots,
            executionPositions, issues, meetingArea, dirty, canUndo, canRedo);
    }

    public MapEditorView(UUID sessionId, long draftRevision, long viewRevision, String mapId, String levelId,
            MapEditorAreaView playArea, MapEditorRegionView daySpawn, List<MapEditorSlotView> slots,
            List<MapEditorRegionView> executionPositions, List<MapEditorIssueView> issues,
            MapEditorRegionView meetingArea, boolean dirty, boolean canUndo, boolean canRedo) {
        this(sessionId, draftRevision, viewRevision, mapId, mapId, levelId, playArea, null, daySpawn, slots,
            executionPositions, issues, meetingArea, dirty, canUndo, canRedo, Map.of(), List.of(), false, "",
            CartographyEditorSummary.unavailable(), net.methanium.veiled.map.model.MapKind.MATCH,
            net.methanium.veiled.map.spatial.SpatialMetadata.EMPTY, null,
            net.methanium.veiled.map.authoring.diagnostic.EditorValidationEvidence.EMPTY, null, PathSourceRef.EMPTY);
    }

    public MapEditorView(UUID sessionId, long revision, String mapId, String levelId,
            MapEditorAreaView playArea, MapEditorRegionView daySpawn, List<MapEditorSlotView> slots,
            List<MapEditorRegionView> executionPositions, List<MapEditorIssueView> issues) {
        this(sessionId, revision, mapId, levelId, playArea, daySpawn, slots,
            executionPositions, issues, null, false, false, false);
    }

    public MapEditorView issuePage(java.util.UUID report, int offset) { return issuePage(report, offset, "", "", "", java.util.List.of()); }
    public MapEditorView issuePage(java.util.UUID report, int offset, String query, String severity, String category, java.util.List<String> translatedCodes) {
        return new MapEditorIssueIndex(this, report).page(offset, query, severity, category, translatedCodes);
    }

    public long revision() { return viewRevision; }

    public MapEditorView {
        slots = List.copyOf(slots);
        executionPositions = List.copyOf(executionPositions);
        issues = List.copyOf(issues);
        gameDefaults = Map.copyOf(gameDefaults);
        editorNames = List.copyOf(editorNames);
        java.util.Objects.requireNonNull(evidence);
        java.util.Objects.requireNonNull(pathSource);
    }
}
