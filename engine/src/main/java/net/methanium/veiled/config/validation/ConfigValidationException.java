package net.methanium.veiled.config.validation;

import java.util.List;

public final class ConfigValidationException extends IllegalArgumentException {
    private final List<ConfigValidationIssue> issues;

    public ConfigValidationException(List<ConfigValidationIssue> issues) {
        super(String.join("\n", issues.stream().map(ConfigValidationIssue::code).toList()));
        this.issues = List.copyOf(issues);
    }

    public List<ConfigValidationIssue> issues() { return issues; }
}
