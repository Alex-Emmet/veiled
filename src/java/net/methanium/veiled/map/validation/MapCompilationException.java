package net.methanium.veiled.map.validation;

import java.util.List;
import java.util.stream.Collectors;

public final class MapCompilationException extends RuntimeException {
    private final List<ValidationIssue> issues;
    private final net.methanium.veiled.map.authoring.diagnostic.ValidationPass source;
    private final java.util.Set<net.methanium.veiled.map.authoring.diagnostic.ValidationPass> completed;

    public MapCompilationException(ValidationIssue issue) { this(List.of(issue)); }

    public MapCompilationException(List<ValidationIssue> issues) {
        this(issues, null, java.util.Set.of());
    }

    private MapCompilationException(List<ValidationIssue> issues,
            net.methanium.veiled.map.authoring.diagnostic.ValidationPass source,
            java.util.Set<net.methanium.veiled.map.authoring.diagnostic.ValidationPass> completed) {
        super(issues.stream().map(ValidationIssue::diagnostic).collect(Collectors.joining("\n")));
        if (issues.isEmpty()) throw new IllegalArgumentException("Compilation failure requires an issue");
        this.issues = List.copyOf(issues);
        this.source = source;
        this.completed = java.util.Set.copyOf(completed);
    }

    public MapCompilationException withCoverage(net.methanium.veiled.map.authoring.diagnostic.ValidationPass source,
            java.util.Set<net.methanium.veiled.map.authoring.diagnostic.ValidationPass> completed) {
        var result = new MapCompilationException(issues, source, completed);
        result.initCause(this);
        return result;
    }
    public net.methanium.veiled.map.authoring.diagnostic.ValidationPass source() { return source; }
    public java.util.Set<net.methanium.veiled.map.authoring.diagnostic.ValidationPass> completed() { return completed; }
    public List<ValidationIssue> issues() { return issues; }
}
