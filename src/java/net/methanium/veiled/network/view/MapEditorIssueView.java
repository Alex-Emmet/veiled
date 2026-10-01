package net.methanium.veiled.network.view;

import net.methanium.veiled.map.validation.IssueSeverity;

public record MapEditorIssueView(IssueSeverity severity, String path, String message, String category) {
    public MapEditorIssueView(IssueSeverity severity, String path, String message) {
        this(severity, path, message, "definition");
    }
}
