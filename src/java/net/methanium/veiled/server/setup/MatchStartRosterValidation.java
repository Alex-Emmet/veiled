package net.methanium.veiled.server.setup;

import java.util.List;

import net.methanium.veiled.map.validation.IssueSeverity;
import net.methanium.veiled.map.validation.ValidationIssue;

public final class MatchStartRosterValidation {
    private MatchStartRosterValidation() {}

    public static PublicRosterPreparation.Ready collectIssues(PublicRosterPreparation.Job job, List<ValidationIssue> issues) {
        var prepared = job.ready();
        if (prepared == null) {
            issues.add(new ValidationIssue(IssueSeverity.ERROR, job.completion().isCompletedExceptionally()
                ? "roster.analysis_unavailable" : "roster.analysis_pending", "roster"));
            return null;
        }

        if (!prepared.pinsFeasible()) {
            issues.add(new ValidationIssue(IssueSeverity.ERROR, "game.admin_role_assignments.invalid", "adminRoleAssignments"));
        }
        prepared.validation().issues().forEach(issue ->
            issues.add(new ValidationIssue(IssueSeverity.ERROR, issue.code(), "roster", issue.arguments())));
        prepared.synergy().forEach(warning ->
            issues.add(new ValidationIssue(IssueSeverity.WARNING, warning.code(), "roster", warning.arguments())));
        return prepared;
    }
}
