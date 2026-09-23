package net.methanium.veiled.server;

import java.util.List;
import java.util.UUID;
import net.methanium.veiled.map.validation.IssueSeverity;
import net.methanium.veiled.map.validation.ValidationIssue;

public record GameStartCheck(List<UUID> players, List<ValidationIssue> issues) {
    public GameStartCheck {
        players = List.copyOf(players);
        issues = List.copyOf(issues);
    }

    public boolean ready() {
        return issues.stream().noneMatch(issue -> issue.severity() == IssueSeverity.ERROR);
    }
}
