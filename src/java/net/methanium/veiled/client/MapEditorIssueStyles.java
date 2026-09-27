package net.methanium.veiled.client;

import net.methanium.veiled.map.validation.IssueSeverity;
import net.methanium.veiled.network.view.MapEditorView;

public final class MapEditorIssueStyles {
    private MapEditorIssueStyles() {}

    public static EditorMarkerKind kind(
            MapEditorView view,
            String path,
            EditorMarkerKind normal) {
        boolean warning = false;
        for (var issue : view.issues()) {
            if (!issue.path().equals(path)) continue;
            if (issue.severity() == IssueSeverity.ERROR) return EditorMarkerKind.INVALID;
            if (issue.severity() == IssueSeverity.WARNING) warning = true;
        }
        return warning ? EditorMarkerKind.WARNING : normal;
    }
}
