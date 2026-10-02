package net.methanium.veiled.network.view;

import net.methanium.veiled.map.validation.IssueSeverity;
import net.methanium.veiled.map.EditorTarget;

import java.util.List;

public record MapEditorIssueView(IssueSeverity severity, String code, String path,
        List<String> arguments, String category, EditorTarget target) {
    public MapEditorIssueView {
        arguments = List.copyOf(arguments);
    }
}
