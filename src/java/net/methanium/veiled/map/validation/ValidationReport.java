package net.methanium.veiled.map.validation;

import java.util.List;

public record ValidationReport(List<ValidationIssue> issues) {
    public ValidationReport { issues = List.copyOf(issues); }
    public boolean valid() {
        return issues.stream().noneMatch(issue -> issue.severity() == IssueSeverity.ERROR);
    }
}
