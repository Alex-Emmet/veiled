package net.methanium.veiled.network.view;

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
        net.methanium.veiled.map.MapKind kind, net.methanium.veiled.map.spatial.SpatialMetadata spatial,
        net.methanium.veiled.hosting.catalogue.MapPanoramaRef panorama) {
    public MapEditorView(UUID sessionId,long draftRevision,long viewRevision,String mapId,String displayName,String levelId,
            MapEditorAreaView playArea,MapEditorVerticalBoundsView verticalBounds,MapEditorRegionView daySpawn,List<MapEditorSlotView> slots,
            List<MapEditorRegionView> executionPositions,List<MapEditorIssueView> issues,MapEditorRegionView meetingArea,boolean dirty,
            boolean canUndo,boolean canRedo,Map<String,String> gameDefaults,List<String> editorNames,boolean saving,String undoAuthor,
            CartographyEditorSummary cartography,net.methanium.veiled.map.MapKind kind,net.methanium.veiled.map.spatial.SpatialMetadata spatial) {
        this(sessionId,draftRevision,viewRevision,mapId,displayName,levelId,playArea,verticalBounds,daySpawn,slots,executionPositions,issues,
            meetingArea,dirty,canUndo,canRedo,gameDefaults,editorNames,saving,undoAuthor,cartography,kind,spatial,null);
    }
    public MapEditorView(UUID sessionId, long draftRevision, long viewRevision, String mapId, String displayName,
            String levelId, MapEditorAreaView playArea, MapEditorVerticalBoundsView verticalBounds, MapEditorRegionView daySpawn,
            List<MapEditorSlotView> slots, List<MapEditorRegionView> executionPositions, List<MapEditorIssueView> issues,
            MapEditorRegionView meetingArea, boolean dirty, boolean canUndo, boolean canRedo, Map<String, String> gameDefaults,
            List<String> editorNames, boolean saving, String undoAuthor, CartographyEditorSummary cartography) {
        this(sessionId, draftRevision, viewRevision, mapId, displayName, levelId, playArea, verticalBounds, daySpawn,
            slots, executionPositions, issues, meetingArea, dirty, canUndo, canRedo, gameDefaults, editorNames, saving, undoAuthor,
            cartography, net.methanium.veiled.map.MapKind.MATCH, net.methanium.veiled.map.spatial.SpatialMetadata.EMPTY);
    }
    public MapEditorView(UUID sessionId, long draftRevision, long viewRevision, String mapId, String displayName,
            String levelId, MapEditorAreaView playArea, MapEditorVerticalBoundsView verticalBounds, MapEditorRegionView daySpawn,
            List<MapEditorSlotView> slots, List<MapEditorRegionView> executionPositions, List<MapEditorIssueView> issues,
            MapEditorRegionView meetingArea, boolean dirty, boolean canUndo, boolean canRedo, Map<String, String> gameDefaults,
            List<String> editorNames, boolean saving, String undoAuthor) {
        this(sessionId, draftRevision, viewRevision, mapId, displayName, levelId, playArea, verticalBounds, daySpawn,
            slots, executionPositions, issues, meetingArea, dirty, canUndo, canRedo, gameDefaults, editorNames, saving,
            undoAuthor, CartographyEditorSummary.unavailable());
    }
    public MapEditorView(UUID sessionId, long draftRevision, long viewRevision, String mapId, String displayName,
            String levelId, MapEditorAreaView playArea, MapEditorVerticalBoundsView verticalBounds, MapEditorRegionView daySpawn,
            List<MapEditorSlotView> slots, List<MapEditorRegionView> executionPositions, List<MapEditorIssueView> issues,
            MapEditorRegionView meetingArea, boolean dirty, boolean canUndo, boolean canRedo, Map<String, String> gameDefaults) {
        this(sessionId, draftRevision, viewRevision, mapId, displayName, levelId, playArea, verticalBounds, daySpawn,
            slots, executionPositions, issues, meetingArea, dirty, canUndo, canRedo, gameDefaults, List.of(), false, "");
    }
    public MapEditorView(UUID sessionId, long revision, String mapId, String levelId,
            MapEditorAreaView playArea, MapEditorRegionView daySpawn, List<MapEditorSlotView> slots,
            List<MapEditorRegionView> executionPositions, List<MapEditorIssueView> issues,
            MapEditorRegionView meetingArea, boolean dirty, boolean canUndo, boolean canRedo) {
        this(sessionId, revision, revision, mapId, mapId, levelId, playArea, null, daySpawn, slots,
            executionPositions, issues, meetingArea, dirty, canUndo, canRedo, Map.of());
    }

    public MapEditorView(UUID sessionId, long draftRevision, long viewRevision, String mapId, String levelId,
            MapEditorAreaView playArea, MapEditorRegionView daySpawn, List<MapEditorSlotView> slots,
            List<MapEditorRegionView> executionPositions, List<MapEditorIssueView> issues,
            MapEditorRegionView meetingArea, boolean dirty, boolean canUndo, boolean canRedo) {
        this(sessionId, draftRevision, viewRevision, mapId, mapId, levelId, playArea, null, daySpawn,
            slots, executionPositions, issues, meetingArea, dirty, canUndo, canRedo, Map.of());
    }

    public MapEditorView(UUID sessionId, long revision, String mapId, String levelId,
            MapEditorAreaView playArea, MapEditorRegionView daySpawn, List<MapEditorSlotView> slots,
            List<MapEditorRegionView> executionPositions, List<MapEditorIssueView> issues) {
        this(sessionId, revision, revision, mapId, mapId, levelId, playArea, null, daySpawn, slots,
            executionPositions, issues, null, false, false, false, Map.of());
    }

    public long revision() { return viewRevision; }

    public MapEditorView {
        slots = List.copyOf(slots);
        executionPositions = List.copyOf(executionPositions);
        issues = List.copyOf(issues);
        gameDefaults = Map.copyOf(gameDefaults);
        editorNames = List.copyOf(editorNames);
    }
}
