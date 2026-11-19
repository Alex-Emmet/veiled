package net.methanium.veiled.game.content.core.roles.policies;

import net.methanium.veiled.game.session.state.*;

import java.util.List;

import net.methanium.veiled.config.role.CoreRoleRuleSettings;
import net.methanium.veiled.game.session.state.RoleRuleValues;
import net.methanium.veiled.game.content.description.PublicRoleRule;
import net.methanium.veiled.game.content.description.PublicRuleArgument;

public final class CoreRolePublicRules {
    private CoreRolePublicRules() {}

    private static final java.util.Map<String, List<String>> SETTING_IDS = java.util.Map.ofEntries(
        java.util.Map.entry("general_deadline", List.of(CoreRoleRuleSettings.GENERAL_DAY_NUMBER.id())),
        java.util.Map.entry("hitman_contract", List.of(CoreRoleRuleSettings.HITMAN_TARGET_LIST_LENGTH.id(),
            CoreRoleRuleSettings.HITMAN_PUBLIC_TARGET_LIST.id())),
        java.util.Map.entry("hitman_progress", List.of(CoreRoleRuleSettings.HITMAN_SHOW_PROGRESS.id())),
        java.util.Map.entry("hunter_threshold", List.of(CoreRoleRuleSettings.HUNTER_TROPHY_THRESHOLD.id())),
        java.util.Map.entry("devourer_threshold", List.of(CoreRoleRuleSettings.DEVOURER_WIN_THRESHOLD.id())),
        java.util.Map.entry("plague_interval_once", List.of(CoreRoleRuleSettings.PLAGUE_INFECTION_INTERVAL.id())),
        java.util.Map.entry("plague_interval_repeat", List.of(CoreRoleRuleSettings.PLAGUE_INFECTION_INTERVAL.id())),
        java.util.Map.entry("plague_spread", List.of(CoreRoleRuleSettings.PLAGUE_SPREAD_BOTH_DIRECTIONS.id())),
        java.util.Map.entry("martyr_day", List.of(CoreRoleRuleSettings.MARTYR_START_DAY.id())),
        java.util.Map.entry("demagogue_threshold", List.of(CoreRoleRuleSettings.DEMAGOGUE_EXECUTION_THRESHOLD.id())),
        java.util.Map.entry("provocateur_copy", List.of(CoreRoleRuleSettings.PROVOCATEUR_COPIES_NIGHT_INFORMATION.id())),
        java.util.Map.entry("potential_information", List.of(CoreRoleRuleSettings.POTENTIAL_ACTUAL_ACTION_DENOMINATOR.id(), CoreRoleRuleSettings.POTENTIAL_ACCURACY_DENOMINATOR.id())),
        java.util.Map.entry("potential_mutations", List.of(CoreRoleRuleSettings.POTENTIAL_MUTATION_DENOMINATOR.id()))
    );

    public static List<String> settingIds(String ruleId) {
        return SETTING_IDS.getOrDefault(ruleId, List.of());
    }

    public static java.util.Set<String> projectedSettingIds(List<PublicRoleRule> rules) {
        return rules.stream().flatMap(rule -> settingIds(rule.ruleId()).stream())
            .collect(java.util.stream.Collectors.toUnmodifiableSet());
    }

    public static List<PublicRoleRule> resolve(RoleRuleValues values) {
        var result = new java.util.ArrayList<PublicRoleRule>();
        result.add(rule("potential_man_villager", "potential_information",
            new PublicRuleArgument.NumberValue("action", values.get(CoreRoleRuleSettings.POTENTIAL_ACTUAL_ACTION_DENOMINATOR)),
            new PublicRuleArgument.NumberValue("accuracy", values.get(CoreRoleRuleSettings.POTENTIAL_ACCURACY_DENOMINATOR))));
        result.add(rule("potential_man_burdener", "potential_mutations",
            new PublicRuleArgument.NumberValue("chance", values.get(CoreRoleRuleSettings.POTENTIAL_MUTATION_DENOMINATOR))));
        result.add(rule("general", "general_deadline", new PublicRuleArgument.NumberValue("day",
            values.get(net.methanium.veiled.config.role.CoreRoleRuleSettings.GENERAL_DAY_NUMBER))));
        result.add(rule("hitman", "hitman_contract",
            new PublicRuleArgument.NumberValue("count", values.get(net.methanium.veiled.config.role.CoreRoleRuleSettings.HITMAN_TARGET_LIST_LENGTH)),
            new PublicRuleArgument.TranslationValue("visibility", "letter.veiled.roster.visibility." +
                (values.get(net.methanium.veiled.config.role.CoreRoleRuleSettings.HITMAN_PUBLIC_TARGET_LIST) ? "public" : "private"))));
        result.add(rule("hitman", "hitman_progress", new PublicRuleArgument.TranslationValue("mode",
            "letter.veiled.roster.setting." +
                (values.get(net.methanium.veiled.config.role.CoreRoleRuleSettings.HITMAN_SHOW_PROGRESS) ? "enabled" : "disabled"))));
        result.add(rule("hunter", "hunter_threshold", new PublicRuleArgument.NumberValue("count",
            values.get(net.methanium.veiled.config.role.CoreRoleRuleSettings.HUNTER_TROPHY_THRESHOLD))));
        result.add(rule("devourer", "devourer_threshold", new PublicRuleArgument.NumberValue("count",
            values.get(net.methanium.veiled.config.role.CoreRoleRuleSettings.DEVOURER_WIN_THRESHOLD))));
        int plagueInterval = values.get(net.methanium.veiled.config.role.CoreRoleRuleSettings.PLAGUE_INFECTION_INTERVAL);
        if (plagueInterval == 0) {
            result.add(rule("plaguebearer", "plague_interval_once"));
        } else {
            result.add(rule("plaguebearer", "plague_interval_repeat",
                new PublicRuleArgument.NumberValue("count", plagueInterval)));
        }
        result.add(rule("plaguebearer", "plague_spread", new PublicRuleArgument.TranslationValue("mode",
            "letter.veiled.roster.plague_spread." + (values.get(net.methanium.veiled.config.role.CoreRoleRuleSettings.PLAGUE_SPREAD_BOTH_DIRECTIONS) ? "both" : "one"))));
        result.add(rule("martyr", "martyr_day", new PublicRuleArgument.NumberValue("day",
            values.get(net.methanium.veiled.config.role.CoreRoleRuleSettings.MARTYR_START_DAY))));
        result.add(rule("demagogue", "demagogue_threshold", new PublicRuleArgument.NumberValue("count",
            values.get(net.methanium.veiled.config.role.CoreRoleRuleSettings.DEMAGOGUE_EXECUTION_THRESHOLD))));
        result.add(rule("provocateur", "provocateur_copy", new PublicRuleArgument.TranslationValue("mode",
            "letter.veiled.roster.setting." + (values.get(net.methanium.veiled.config.role.CoreRoleRuleSettings.PROVOCATEUR_COPIES_NIGHT_INFORMATION) ? "enabled" : "disabled"))));
        return List.copyOf(result);
    }

    private static PublicRoleRule rule(String owner, String id, PublicRuleArgument... arguments) {
        return new PublicRoleRule(owner, id, List.of(arguments));
    }
}
