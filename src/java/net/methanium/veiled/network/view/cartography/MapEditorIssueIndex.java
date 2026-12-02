package net.methanium.veiled.network.view.cartography;

import java.util.List;
import java.util.Set;
import java.util.UUID;
import net.methanium.veiled.map.authoring.diagnostic.EditorIssueKey;
import net.methanium.veiled.map.authoring.diagnostic.EditorValidationEvidence;
import net.methanium.veiled.map.authoring.diagnostic.ValidationPass;
import net.methanium.veiled.map.validation.IssueSeverity;

public final class MapEditorIssueIndex {
    private record Filter(String query, String severity, String category, Set<String> translatedCodes) {}
    private final MapEditorView view;
    private final UUID report;
    private final List<ValidationPass> sources;
    private final String[] searchable;
    private final java.util.BitSet ambiguous = new java.util.BitSet();
    private final int errors;
    private final java.util.Map<Filter, int[]> filters = new java.util.LinkedHashMap<>();

    public MapEditorIssueIndex(MapEditorView view, UUID report) {
        this.view = view;
        this.report = report;
        sources = view.evidence().sources().size() == view.issues().size() ? view.evidence().sources()
            : java.util.Collections.nCopies(view.issues().size(), ValidationPass.UNKNOWN);
        searchable = new String[view.issues().size()];
        var counts = new java.util.HashMap<EditorIssueKey, Integer>();
        int errorCount = 0;
        for (int index = 0; index < view.issues().size(); index++) {
            var issue = view.issues().get(index);
            counts.merge(EditorIssueKey.from(sources.get(index), issue), 1, Integer::sum);
            searchable[index] = (issue.code() + " " + issue.path() + " " + issue.category() + " " + String.join(" ", issue.arguments()))
                .toLowerCase(java.util.Locale.ROOT);
            if (issue.severity() == IssueSeverity.ERROR) errorCount++;
        }
        errors = errorCount;
        for (int index = 0; index < view.issues().size(); index++) {
            if (counts.get(EditorIssueKey.from(sources.get(index), view.issues().get(index))) > 1) ambiguous.set(index);
        }
    }

    public MapEditorView page(int offset, String query, String severity, String category, List<String> translatedCodes) {
        if (offset < 0) throw new IllegalArgumentException("Negative issue page offset");
        var filter = new Filter(query.strip().toLowerCase(java.util.Locale.ROOT), severity, category, Set.copyOf(translatedCodes));
        int[] indices = filters.get(filter);
        if (indices == null) {
            indices = java.util.stream.IntStream.range(0, view.issues().size()).filter(index -> {
                var issue = view.issues().get(index);
                return (filter.severity().isEmpty() || issue.severity().name().equals(filter.severity()))
                    && (filter.category().isEmpty() || issue.category().equals(filter.category()))
                    && (filter.query().isEmpty() || filter.translatedCodes().contains(issue.code()) || searchable[index].contains(filter.query()));
            }).toArray();
            if (filters.size() == 8) filters.remove(filters.keySet().iterator().next());
            filters.put(filter, indices);
        }
        int first = Math.min(offset, indices.length);
        int last = (int) Math.min((long) first + 256, indices.length);
        var issues = new java.util.ArrayList<MapEditorIssueView>(last - first);
        var passes = new java.util.ArrayList<ValidationPass>(last - first);
        var duplicates = new java.util.HashSet<Integer>();
        for (int index = first; index < last; index++) {
            int original = indices[index];
            issues.add(view.issues().get(original));
            passes.add(sources.get(original));
            if (ambiguous.get(original)) duplicates.add(index - first);
        }
        var evidence = new EditorValidationEvidence(view.evidence().current(), view.evidence().completed(), passes,
            view.evidence().positionalGeneration(), report, first, indices.length, errors, view.issues().size() - errors, duplicates);
        return new MapEditorView(view.sessionId(), view.draftRevision(), view.viewRevision(), view.mapId(), view.displayName(), view.levelId(),
            view.playArea(), view.verticalBounds(), view.daySpawn(), view.slots(), view.executionPositions(), issues, view.meetingArea(),
            view.dirty(), view.canUndo(), view.canRedo(), view.gameDefaults(), view.editorNames(), view.saving(), view.undoAuthor(),
            view.cartography(), view.kind(), view.spatial(), view.panorama(), evidence, view.saveProgress(), view.pathSource());
    }
}
