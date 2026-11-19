package net.methanium.veiled.server.diagnostic;

import java.util.List;
import java.util.Objects;
import net.methanium.veiled.config.validation.ConfigValidationIssue;
import net.methanium.veiled.map.validation.IssueLocation;
import net.methanium.veiled.map.validation.ValidationIssue;

public record DiagnosticIssue(String translationKey, List<String> arguments, String path, IssueLocation location) {
    public DiagnosticIssue {
        Objects.requireNonNull(translationKey);
        arguments = List.copyOf(arguments);
        path = path == null ? "" : path;
    }

    public static DiagnosticIssue from(ValidationIssue issue) {
        return new DiagnosticIssue(issue.translationKey(), issue.arguments(), issue.path(), issue.location());
    }

    public static DiagnosticIssue fromConfig(ConfigValidationIssue issue) {
        return new DiagnosticIssue(issue.translationKey(), issue.arguments(), issue.settingId(), null);
    }
}
