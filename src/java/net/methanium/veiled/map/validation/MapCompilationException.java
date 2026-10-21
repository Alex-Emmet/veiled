package net.methanium.veiled.map.validation;

import java.util.List;
import java.util.stream.Collectors;

public final class MapCompilationException extends RuntimeException {
    private final List<ValidationIssue> issues;

    public MapCompilationException(ValidationIssue issue) { this(List.of(issue)); }

    public MapCompilationException(List<ValidationIssue> issues) {
        super(issues.stream().map(ValidationIssue::diagnostic).collect(Collectors.joining("\n")));
        if (issues.isEmpty()) throw new IllegalArgumentException("Compilation failure requires an issue");
        this.issues = List.copyOf(issues);
    }

    public List<ValidationIssue> issues() { return issues; }
}
