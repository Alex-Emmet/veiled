package net.methanium.veiled.map.validation;

import java.util.List;

public record ValidationIssue(IssueSeverity severity, String code, String path, List<String> arguments) {
    public ValidationIssue(IssueSeverity severity, String code, String path) {
        this(severity, code, path, List.of());
    }

    public ValidationIssue {
        arguments = List.copyOf(arguments);
    }

    public String translationKey() { return "validation.veiled." + code; }

    public String diagnostic() { return code + " " + path + " " + arguments; }
}
