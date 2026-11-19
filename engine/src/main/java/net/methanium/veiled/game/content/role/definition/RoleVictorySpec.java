package net.methanium.veiled.game.content.role.definition;

import java.util.List;
import net.methanium.veiled.game.mechanics.win.rules.RoleWinRule;
import net.methanium.veiled.game.mechanics.win.rules.WinSuppressionRule;

public record RoleVictorySpec(List<RoleWinRule> winRules, List<WinSuppressionRule> suppressions) {
    public RoleVictorySpec { winRules = List.copyOf(winRules); suppressions = List.copyOf(suppressions); }
}
