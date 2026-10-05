package net.methanium.veiled.game.core;

import net.methanium.veiled.config.GameConfig;
import net.methanium.veiled.game.role.RosterConfiguration;

public final class GeneralRules {
    private GeneralRules() {}

    public static int deadline(GameConfig config, RosterConfiguration roster) {
        return net.methanium.veiled.config.role.CoreRoleRuleSettings.GENERAL_DAY_NUMBER.resolve(
            new net.methanium.veiled.config.role.RoleRuleConfig(config.roleRules().values()), roster);
    }

    public static void validate(GameConfig config, RosterConfiguration roster) {
        if (roster.possibleRoleIds().contains("general") && deadline(config, roster) <= 0) {
            throw new IllegalArgumentException("General requires a positive public deadline");
        }
    }
}
