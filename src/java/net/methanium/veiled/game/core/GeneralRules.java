package net.methanium.veiled.game.core;

import net.methanium.veiled.config.GameConfig;
import net.methanium.veiled.game.role.RosterConfiguration;

public final class GeneralRules {
    private GeneralRules() {}

    public static int deadline(GameConfig config, RosterConfiguration roster) {
        int configured = config.generalDayNumber();
        return configured > 0 ? configured : roster.publicCounts().villagers();
    }

    public static void validate(GameConfig config, RosterConfiguration roster) {
        if (roster.possibleRoleIds().contains("general") && deadline(config, roster) <= 0) {
            throw new IllegalArgumentException("General requires a positive public deadline");
        }
    }
}
