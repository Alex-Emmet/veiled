package net.methanium.veiled.game.core;

import java.util.List;

import net.methanium.veiled.game.RoleRuleValues;
import net.methanium.veiled.network.view.PublicRoleRuleView;
import net.methanium.veiled.network.view.PublicRuleArgumentView;

public final class CoreRolePublicRules {
    private CoreRolePublicRules() {}

    public static List<PublicRoleRuleView> resolve(RoleRuleValues values) {
        var result = new java.util.ArrayList<PublicRoleRuleView>();
        result.add(rule("general", "general_deadline", PublicRuleArgumentView.number("day",
            values.get(net.methanium.veiled.config.role.CoreRoleRuleSettings.GENERAL_DAY_NUMBER))));
        result.add(rule("hitman", "hitman_contract",
            PublicRuleArgumentView.number("count", values.get(net.methanium.veiled.config.role.CoreRoleRuleSettings.HITMAN_TARGET_LIST_LENGTH)),
            PublicRuleArgumentView.translation("visibility", "letter.veiled.roster.visibility." +
                (values.get(net.methanium.veiled.config.role.CoreRoleRuleSettings.HITMAN_PUBLIC_TARGET_LIST) ? "public" : "private"))));
        result.add(rule("hitman", "hitman_progress", PublicRuleArgumentView.translation("mode",
            "letter.veiled.roster.setting." +
                (values.get(net.methanium.veiled.config.role.CoreRoleRuleSettings.HITMAN_SHOW_PROGRESS) ? "enabled" : "disabled"))));
        result.add(rule("hunter", "hunter_threshold", PublicRuleArgumentView.number("count",
            values.get(net.methanium.veiled.config.role.CoreRoleRuleSettings.HUNTER_TROPHY_THRESHOLD))));
        result.add(rule("devourer", "devourer_threshold", PublicRuleArgumentView.number("count",
            values.get(net.methanium.veiled.config.role.CoreRoleRuleSettings.DEVOURER_WIN_THRESHOLD))));
        int plagueInterval = values.get(net.methanium.veiled.config.role.CoreRoleRuleSettings.PLAGUE_INFECTION_INTERVAL);
        if (plagueInterval == 0) {
            result.add(rule("plaguebearer", "plague_interval_once"));
        } else {
            result.add(rule("plaguebearer", "plague_interval_repeat",
                PublicRuleArgumentView.number("count", plagueInterval)));
        }
        result.add(rule("plaguebearer", "plague_spread", PublicRuleArgumentView.translation("mode",
            "letter.veiled.roster.plague_spread." + (values.get(net.methanium.veiled.config.role.CoreRoleRuleSettings.PLAGUE_SPREAD_BOTH_DIRECTIONS) ? "both" : "one"))));
        result.add(rule("martyr", "martyr_day", PublicRuleArgumentView.number("day",
            values.get(net.methanium.veiled.config.role.CoreRoleRuleSettings.MARTYR_START_DAY))));
        result.add(rule("demagogue", "demagogue_threshold", PublicRuleArgumentView.number("count",
            values.get(net.methanium.veiled.config.role.CoreRoleRuleSettings.DEMAGOGUE_EXECUTION_THRESHOLD))));
        result.add(rule("provocateur", "provocateur_copy", PublicRuleArgumentView.translation("mode",
            "letter.veiled.roster.setting." + (values.get(net.methanium.veiled.config.role.CoreRoleRuleSettings.PROVOCATEUR_COPIES_NIGHT_INFORMATION) ? "enabled" : "disabled"))));
        return List.copyOf(result);
    }

    private static PublicRoleRuleView rule(String owner, String id, PublicRuleArgumentView... arguments) {
        return new PublicRoleRuleView(owner, id, List.of(arguments));
    }
}
