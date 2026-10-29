package net.methanium.veiled.network.view;

import net.methanium.veiled.map.validation.IssueSeverity;
import net.methanium.veiled.map.EditorTarget;

import java.util.List;

public record MapEditorIssueView(IssueSeverity severity, String code, String path,
        List<String> arguments, String category, EditorTarget target,
        net.methanium.veiled.map.validation.IssueLocation location,
        net.methanium.veiled.map.cartography.CartographyIssueTarget cartography) {
    public MapEditorIssueView(IssueSeverity severity, String code, String path, List<String> arguments,
            String category, EditorTarget target, net.methanium.veiled.map.validation.IssueLocation location) {
        this(severity, code, path, arguments, category, target, location, null);
    }
    public MapEditorIssueView(IssueSeverity severity, String code, String path, List<String> arguments,
            String category, EditorTarget target) {
        this(severity, code, path, arguments, category, target, null, null);
    }
    public MapEditorIssueView {
        arguments = List.copyOf(arguments);
    }
}
