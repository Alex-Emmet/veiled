package net.methanium.veiled.network.view;

import net.methanium.veiled.map.validation.IssueSeverity;
import net.methanium.veiled.map.EditorTarget;

public record MapEditorIssueView(IssueSeverity severity, String path, String message, String category, EditorTarget target) {
    public MapEditorIssueView(IssueSeverity severity, String path, String message, String category) {
        this(severity, path, message, category, null);
    }
    public MapEditorIssueView(IssueSeverity severity, String path, String message) {
        this(severity, path, message, "definition", null);
    }
}
