package net.methanium.veiled.game;

import net.methanium.veiled.config.GameConfig;
import net.methanium.veiled.game.role.RosterConfiguration;
import net.methanium.veiled.game.core.GeneralRules;

public record MatchParameters(int generalDeadlineDay) {
    public MatchParameters {
        if (generalDeadlineDay <= 0) {
            throw new IllegalArgumentException("General deadline day must be positive");
        }
    }

    public static MatchParameters snapshot(GameConfig config, RosterConfiguration roster) {
        int deadline = GeneralRules.deadline(config, roster);
        return new MatchParameters(Math.max(1, deadline));
    }
}
