package net.methanium.veiled.server.setup;

import net.methanium.veiled.server.*;

import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import net.methanium.veiled.map.validation.IssueSeverity;
import net.methanium.veiled.map.validation.ValidationIssue;

public record GameStartCheck(List<UUID> players, Set<UUID> connectedPlayers,
        Map<UUID, String> playerNames, List<ValidationIssue> issues) {
    public GameStartCheck {
        players = List.copyOf(players);
        connectedPlayers = Set.copyOf(connectedPlayers);
        playerNames = Map.copyOf(playerNames);
        issues = List.copyOf(issues);
    }

    public boolean ready() {
        return issues.stream().noneMatch(issue -> issue.severity() == IssueSeverity.ERROR);
    }
}
