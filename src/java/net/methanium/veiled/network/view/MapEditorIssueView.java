package net.methanium.veiled.network.view;

import net.methanium.veiled.map.validation.IssueSeverity;

public record MapEditorIssueView(IssueSeverity severity, String path, String message) {}
