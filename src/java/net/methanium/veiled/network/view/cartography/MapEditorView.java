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
        net.methanium.veiled.map.authoring.progress.EditorSaveProgress saveProgress) {
    public MapEditorView(UUID sessionId, long draftRevision, long viewRevision, String mapId, String displayName, String levelId,
            MapEditorAreaView playArea, MapEditorVerticalBoundsView verticalBounds, MapEditorRegionView daySpawn,
            List<MapEditorSlotView> slots, List<MapEditorRegionView> executionPositions, List<MapEditorIssueView> issues,
            MapEditorRegionView meetingArea, boolean dirty, boolean canUndo, boolean canRedo, Map<String, String> gameDefaults,
            List<String> editorNames, boolean saving, String undoAuthor, CartographyEditorSummary cartography,
            net.methanium.veiled.map.model.MapKind kind, net.methanium.veiled.map.spatial.SpatialMetadata spatial,
            net.methanium.veiled.hosting.catalogue.release.MapPanoramaRef panorama) {
        this(sessionId, draftRevision, viewRevision, mapId, displayName, levelId, playArea, verticalBounds, daySpawn, slots,
            executionPositions, issues, meetingArea, dirty, canUndo, canRedo, gameDefaults, editorNames, saving, undoAuthor,
            cartography, kind, spatial, panorama, net.methanium.veiled.map.authoring.diagnostic.EditorValidationEvidence.EMPTY, null);
    }
    public MapEditorView(UUID sessionId,long draftRevision,long viewRevision,String mapId,String displayName,String levelId,
            MapEditorAreaView playArea,MapEditorVerticalBoundsView verticalBounds,MapEditorRegionView daySpawn,List<MapEditorSlotView> slots,
            List<MapEditorRegionView> executionPositions,List<MapEditorIssueView> issues,MapEditorRegionView meetingArea,boolean dirty,
            boolean canUndo,boolean canRedo,Map<String,String> gameDefaults,List<String> editorNames,boolean saving,String undoAuthor,
            CartographyEditorSummary cartography,net.methanium.veiled.map.model.MapKind kind,net.methanium.veiled.map.spatial.SpatialMetadata spatial) {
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
            cartography, net.methanium.veiled.map.model.MapKind.MATCH, net.methanium.veiled.map.spatial.SpatialMetadata.EMPTY);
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

    public MapEditorView issuePage(java.util.UUID report, int offset) { return issuePage(report, offset, "", "", "", java.util.List.of()); }
    public MapEditorView issuePage(java.util.UUID report, int offset, String query, String severity, String category, java.util.List<String> translatedCodes) {
        String needle = query.strip().toLowerCase(java.util.Locale.ROOT);
        var indices = java.util.stream.IntStream.range(0, issues.size()).filter(i -> {
            var issue = issues.get(i);
            return (severity.isEmpty() || issue.severity().name().equals(severity))
                && (category.isEmpty() || issue.category().equals(category))
                && (needle.isEmpty() || translatedCodes.contains(issue.code()) || (issue.code() + " " + issue.path() + " " + issue.category() + " " + String.join(" ", issue.arguments()))
                    .toLowerCase(java.util.Locale.ROOT).contains(needle));
        }).boxed().toList();
        var filtered = indices.stream().map(issues::get).toList();
        int start = Math.min(offset, filtered.size()), end = Math.min(start + 256, filtered.size());
        var sources = evidence.sources().size() == issues.size() ? indices.subList(start, end).stream().map(evidence.sources()::get).toList() : java.util.Collections.<net.methanium.veiled.map.authoring.diagnostic.ValidationPass>nCopies(end - start, net.methanium.veiled.map.authoring.diagnostic.ValidationPass.UNKNOWN);
        int errors = (int) issues.stream().filter(issue -> issue.severity() == net.methanium.veiled.map.validation.IssueSeverity.ERROR).count();
        var counts = new java.util.HashMap<Object, Integer>();
        for (int i = 0; i < issues.size(); i++) counts.merge(issueIdentity(i), 1, Integer::sum);
        var ambiguous = new java.util.HashSet<Integer>();
        for (int i = start; i < end; i++) if (counts.get(issueIdentity(indices.get(i))) > 1) ambiguous.add(i - start);
        var pageEvidence = new net.methanium.veiled.map.authoring.diagnostic.EditorValidationEvidence(evidence.current(), evidence.completed(), sources,
            evidence.positionalGeneration(), report, start, filtered.size(), errors, issues.size() - errors, ambiguous);
        return new MapEditorView(sessionId, draftRevision, viewRevision, mapId, displayName, levelId, playArea, verticalBounds, daySpawn,
            slots, executionPositions, filtered.subList(start, end), meetingArea, dirty, canUndo, canRedo, gameDefaults, editorNames,
            saving, undoAuthor, cartography, kind, spatial, panorama, pageEvidence, saveProgress);
    }

    private Object issueIdentity(int index) {
        var pass = evidence.sources().size() == issues.size() ? evidence.sources().get(index) : net.methanium.veiled.map.authoring.diagnostic.ValidationPass.UNKNOWN;
        return net.methanium.veiled.map.authoring.diagnostic.EditorIssueKey.from(pass, issues.get(index));
    }

    public long revision() { return viewRevision; }

    public MapEditorView {
        slots = List.copyOf(slots);
        executionPositions = List.copyOf(executionPositions);
        issues = List.copyOf(issues);
        gameDefaults = Map.copyOf(gameDefaults);
        editorNames = List.copyOf(editorNames);
        java.util.Objects.requireNonNull(evidence);
    }
}
