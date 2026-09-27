package net.methanium.veiled.game.information;

import java.util.List;
import java.util.Objects;

import net.methanium.veiled.game.role.RosterScenario;

public record PublicRosterModel(int playerCount, List<RosterScenario> scenarios) {
    public PublicRosterModel {
        if (playerCount < 0) throw new IllegalArgumentException("playerCount cannot be negative");
        scenarios = List.copyOf(Objects.requireNonNull(scenarios));
    }

    public boolean roleCanAppear(String roleId) {
        return scenarios.stream().anyMatch(scenario -> scenario.canContain(roleId));
    }
}
