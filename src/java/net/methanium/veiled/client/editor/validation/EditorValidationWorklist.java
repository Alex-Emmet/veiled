package net.methanium.veiled.client.editor.validation;

import java.util.List;
import java.util.Locale;
import java.util.Objects;
import net.methanium.veiled.map.validation.IssueSeverity;
import net.methanium.veiled.network.view.cartography.MapEditorIssueView;
import net.methanium.veiled.network.view.cartography.MapEditorView;

/** Attachment-scoped filtering and the last validation destination. */
public final class EditorValidationWorklist {
    public enum State { REPORTED, RESOLVED, RECHECK_REQUIRED, RESULT_NOT_LOADED, TARGET_CHANGED }
    private static net.methanium.veiled.map.authoring.diagnostic.EditorIssueKey key(MapEditorView view, int index) {
        var sources = view.evidence().sources();
        var source = sources.size() == view.issues().size() ? sources.get(index)
            : net.methanium.veiled.map.authoring.diagnostic.ValidationPass.UNKNOWN;
        return net.methanium.veiled.map.authoring.diagnostic.EditorIssueKey.from(source, view.issues().get(index));
    }
    private List<Integer> matches(MapEditorView view) { return matches(view, selected); }
    private List<Integer> matches(MapEditorView view, net.methanium.veiled.map.authoring.diagnostic.EditorIssueKey key) {
        return java.util.stream.IntStream.range(0, view.issues().size()).filter(index -> key(view, index).equals(key)).boxed().toList();
    }
    public net.methanium.veiled.map.authoring.diagnostic.EditorIssueKey selectedKey() { return selected; }
    public net.methanium.veiled.map.authoring.diagnostic.EditorIssueKey keyFor(MapEditorView view, MapEditorIssueView issue) {
        int index = view == null ? -1 : view.issues().indexOf(issue);
        if (index < 0 || view.issues().lastIndexOf(issue) != index || view.evidence().ambiguous().contains(index)) return null;
        var key = key(view, index);
        return matches(view, key).size() == 1 ? key : null;
    }
    public MapEditorIssueView resolve(MapEditorView view, net.methanium.veiled.map.authoring.diagnostic.EditorIssueKey key) {
        if (view == null || key == null) return null;
        var found = matches(view, key);
        return found.size() == 1 ? view.issues().get(found.getFirst()) : null;
    }
    private boolean technicalDetails;
    public boolean technicalDetails() { return technicalDetails; }
    public void toggleTechnicalDetails() { technicalDetails = !technicalDetails; }
    private String query = "";
    private IssueSeverity severity;
    private String category;
    private net.methanium.veiled.map.authoring.diagnostic.EditorIssueKey selected;
    private MapEditorIssueView lastSelected;
    private long selectedGeneration;
    private record Row(net.methanium.veiled.map.authoring.diagnostic.EditorIssueKey key, int top) {}
    private final java.util.List<Row> rows = new java.util.ArrayList<>();
    private net.methanium.veiled.map.authoring.diagnostic.EditorIssueKey anchor;
    private int anchorOffset, anchorIndex;
    private int scrollOffset;

    public String query() { return query; }
    public void query(String value) { query = value; }
    public IssueSeverity severity() { return severity; }
    public String severityId() { return severity == null ? "" : severity.name(); }
    public String categoryId() { return category == null ? "" : category; }
    private int requestedOffset;
    public int requestedOffset() { return requestedOffset; }
    private String searchLanguage = "";
    private java.util.List<String> translatedCodes = java.util.List.of();
    public void refreshLanguage(MapEditorView view) {
        String language = net.minecraft.client.Minecraft.getInstance().getLanguageManager().getSelected();
        if (!query.isEmpty() && !language.equals(searchLanguage)) requestPage(view, 0);
    }
    public java.util.List<String> translatedCodes() { return translatedCodes; }
    public void requestPage(MapEditorView view, int offset) {
        searchLanguage = net.minecraft.client.Minecraft.getInstance().getLanguageManager().getSelected();
        translatedCodes = ValidationSearchTranslations.matchingCodes(query);
        requestedOffset = offset;
        net.fabricmc.fabric.api.client.networking.v1.ClientPlayNetworking.send(new net.methanium.veiled.network.payload.cartography.MapEditorIssuePageRequest(
            view.sessionId(), view.evidence().reportId(), offset, query, severityId(), categoryId(), translatedCodes));
    }
    public void cycleSeverity() { severity = severity == null ? IssueSeverity.ERROR : severity == IssueSeverity.ERROR ? IssueSeverity.WARNING : null; }
    public String category() { return category; }
    public void cycleCategory(List<String> categories) {
        if (categories.isEmpty()) { category = null; return; }
        int index = category == null ? -1 : categories.indexOf(category);
        category = index + 1 >= categories.size() ? null : categories.get(index + 1);
    }
    public void beginRows() { rows.clear(); }
    public void row(MapEditorView view, MapEditorIssueView issue, int top) {
        int index = view.issues().indexOf(issue);
        if (index >= 0 && view.issues().lastIndexOf(issue) == index) rows.add(new Row(key(view, index), top));
    }
    public void select(MapEditorView view, MapEditorIssueView issue, int scroll, int viewportTop) {
        int index = view.issues().indexOf(issue);
        if (index < 0 || view.issues().lastIndexOf(issue) != index) { selected = null; return; }
        selected = key(view, index); lastSelected = issue; selectedGeneration = view.evidence().positionalGeneration(); scrollOffset = scroll;
        anchor = null;
        for (int i = 0; i < rows.size(); i++) {
            var row = rows.get(i);
            if (row.top() <= viewportTop || anchor == null) {
                anchor = row.key(); anchorOffset = viewportTop - row.top(); anchorIndex = i;
            }
            if (row.top() > viewportTop) break;
        }
    }
    public boolean hasSelection() { return selected != null; }
    public int scrollOffset(int viewportTop) {
        if (rows.isEmpty() || anchor == null) return scrollOffset;
        var match = rows.stream().filter(row -> row.key().equals(anchor)).toList();
        var row = match.size() == 1 ? match.getFirst() : rows.get(Math.min(anchorIndex, rows.size() - 1));
        return Math.max(0, row.top() - viewportTop + anchorOffset);
    }
    public State state(MapEditorView view) {
        if (selected == null || view == null) return State.TARGET_CHANGED;
        if (selected.subject() instanceof net.methanium.veiled.map.authoring.diagnostic.EditorIssueSubject.Path path) {
            var source = net.methanium.veiled.client.editor.navigation.ClientPathSource.source(view);
            if (source == null) return State.RESULT_NOT_LOADED;
            if (!path.target().exists(source)) return State.TARGET_CHANGED;
        }
        int count = matches(view).size();
        if (count > 1 || count == 1 && view.evidence().ambiguous().contains(matches(view).getFirst())) return State.TARGET_CHANGED;
        if (selected.subject() instanceof net.methanium.veiled.map.authoring.diagnostic.EditorIssueSubject.Marker subject
                && (subject.target().kind() == net.methanium.veiled.map.authoring.target.EditorTargetKind.HOUSE
                    || subject.target().kind() == net.methanium.veiled.map.authoring.target.EditorTargetKind.SEAT
                    || subject.target().kind() == net.methanium.veiled.map.authoring.target.EditorTargetKind.EXECUTION)
                && (selectedGeneration < 0 || view.evidence().positionalGeneration() != selectedGeneration)) return State.TARGET_CHANGED;
        var stamp = view.evidence().completed().get(selected.source());
        var current = view.evidence().current();
        if (stamp == null) return State.RECHECK_REQUIRED;
        boolean currentPass = switch (selected.source()) {
            case DEFINITION -> stamp.draftRevision() == current.draftRevision();
            case CARTOGRAPHY -> stamp.cartographyRevision() == current.cartographyRevision();
            case WORLD, TOPOLOGY, NAVIGATION, ACOUSTIC_VALIDATION -> stamp.draftRevision() == current.draftRevision()
                && stamp.worldRevision() == current.worldRevision();
            case UNKNOWN -> false;
        };
        if (!currentPass) return State.RECHECK_REQUIRED;
        if (count == 1) return State.REPORTED;
        return view.evidence().total() > view.issues().size() || !query.isEmpty() || severity != null || category != null
            ? State.RESULT_NOT_LOADED : State.RESOLVED;
    }
    public MapEditorIssueView selected(MapEditorView view) {
        if (state(view) != State.REPORTED) return lastSelected;
        return view.issues().get(matches(view).getFirst());
    }
    public List<MapEditorIssueView> filter(List<MapEditorIssueView> issues) {
        String needle = query.strip().toLowerCase(Locale.ROOT);
        return issues.stream().filter(issue -> severity == null || issue.severity() == severity)
            .filter(issue -> category == null || Objects.equals(category, issue.category()))
            .filter(issue -> needle.isEmpty() || (issue.code() + " " + issue.path() + " "
                + net.methanium.veiled.client.editor.MapEditorIssueText.message(issue).getString()).toLowerCase(Locale.ROOT).contains(needle))
            .sorted(java.util.Comparator.comparing((MapEditorIssueView issue) -> issue.severity() != IssueSeverity.ERROR)
                .thenComparing(MapEditorIssueView::category)).toList();
    }
    public void clear() { searchLanguage = ""; translatedCodes = java.util.List.of(); requestedOffset = 0; technicalDetails = false; query = ""; severity = null; category = null; selected = null; lastSelected = null; anchor = null; rows.clear(); scrollOffset = 0; }
}
