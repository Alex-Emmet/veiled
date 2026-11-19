package net.methanium.veiled.config.role;

import java.util.List;
import java.util.function.BiFunction;

import net.methanium.veiled.config.validation.ConfigValidationIssue;
import net.methanium.veiled.config.settings.GameSettingType;

public final class CoreRoleRuleSettings {
    private CoreRoleRuleSettings() {}

    public static final RoleRuleSetting<Integer> GENERAL_DAY_NUMBER = integer("generalDayNumber", "general", 0, true, "general_day_negative",
        (value, roster) -> value > 0 ? value : roster.publicCounts().villagers(), none());
    public static final RoleRuleSetting<Integer> HITMAN_TARGET_LIST_LENGTH = integer("hitmanTargetListLength", "hitman", 0, true, "hitman_length_negative",
        (value, roster) -> value > 0 ? value : roster.publicCounts().villagers() - 1,
        (value, context) -> {
            if (!context.roster().possibleRoleIds().contains("hitman")) return List.of();
            int maximum = context.roster().publicCounts().villagers() + context.roster().publicCounts().burdeners();
            if (value < 1) return List.of(issue("hitman_length_unresolvable", "hitmanTargetListLength"));
            return value > maximum ? List.of(issue("hitman_length_exceeds_roster", "hitmanTargetListLength", value, maximum)) : List.of();
        });
    public static final RoleRuleSetting<Boolean> HITMAN_PUBLIC_TARGET_LIST = bool("hitmanPublicTargetList", "hitman", false);
    public static final RoleRuleSetting<Boolean> HITMAN_SHOW_PROGRESS = bool("hitmanShowProgress", "hitman", true);
    public static final RoleRuleSetting<Integer> HUNTER_TROPHY_THRESHOLD = integer("hunterTrophyThreshold", "hunter", 0, true, "hunter_threshold_negative",
        (value, roster) -> value > 0 ? value : roster.publicCounts().villagers(),
        (value, context) -> context.roster().possibleRoleIds().contains("hunter") && value < 1
            ? List.of(issue("hunter_threshold_unresolvable", "hunterTrophyThreshold")) : List.of());
    public static final RoleRuleSetting<Integer> DEVOURER_WIN_THRESHOLD = integer("devourerWinThreshold", "devourer", 0, true, "devourer_threshold_negative",
        (value, roster) -> value > 0 ? value : roster.publicCounts().villagers(),
        (value, context) -> {
            if (!context.roster().possibleRoleIds().contains("devourer")) return List.of();
            int maximum = Math.max(0, context.playerCount() - 1);
            if (value < 1) return List.of(issue("devourer_threshold_unresolvable", "devourerWinThreshold"));
            return value > maximum ? List.of(issue("devourer_threshold_exceeds_players", "devourerWinThreshold", value, maximum)) : List.of();
        });
    public static final RoleRuleSetting<Integer> PLAGUE_INFECTION_INTERVAL = integer("plagueInfectionInterval", "plaguebearer", 0, false, "plague_interval_negative",
        (value, roster) -> value, none());
    public static final RoleRuleSetting<Boolean> PLAGUE_SPREAD_BOTH_DIRECTIONS = bool("plagueSpreadBothDirections", "plaguebearer", false);
    public static final RoleRuleSetting<Integer> MARTYR_START_DAY = integer("martyrStartDay", "martyr", 0, true, "martyr_day_negative",
        (value, roster) -> value > 0 ? value : roster.publicCounts().villagers() + roster.publicCounts().burdeners(),
        (value, context) -> context.roster().possibleRoleIds().contains("martyr") && value < 1
            ? List.of(issue("martyr_day_unresolvable", "martyrStartDay")) : List.of());
    public static final RoleRuleSetting<Integer> DEMAGOGUE_EXECUTION_THRESHOLD = integer("demagogueExecutionThreshold", "demagogue", 0, true, "demagogue_threshold_negative",
        (value, roster) -> value > 0 ? value : roster.publicCounts().villagers() + 1,
        (value, context) -> {
            if (!context.roster().possibleRoleIds().contains("demagogue")) return List.of();
            if (value < 1) return List.of(issue("demagogue_threshold_unresolvable", "demagogueExecutionThreshold"));
            return value > context.playerCount() ? List.of(issue("demagogue_threshold_exceeds_players", "demagogueExecutionThreshold", value, context.playerCount())) : List.of();
        });
    public static final RoleRuleSetting<Boolean> PROVOCATEUR_COPIES_NIGHT_INFORMATION = bool("provocateurCopiesNightInformation", "provocateur", true);
    public static final RoleRuleSetting<Integer> POTENTIAL_ACTUAL_ACTION_DENOMINATOR = positive("potentialActualActionDenominator", "potential_man_villager", 3);
    public static final RoleRuleSetting<Integer> POTENTIAL_ACCURACY_DENOMINATOR = positive("potentialAccuracyDenominator", "potential_man_villager", 3);
    public static final RoleRuleSetting<Integer> POTENTIAL_MUTATION_DENOMINATOR = positive("potentialMutationDenominator", "potential_man_burdener", 3);

    private static final List<RoleRuleSetting<?>> ALL = List.of(GENERAL_DAY_NUMBER, HITMAN_TARGET_LIST_LENGTH,
        HITMAN_PUBLIC_TARGET_LIST, HITMAN_SHOW_PROGRESS, HUNTER_TROPHY_THRESHOLD, DEVOURER_WIN_THRESHOLD,
        PLAGUE_INFECTION_INTERVAL, PLAGUE_SPREAD_BOTH_DIRECTIONS, MARTYR_START_DAY,
        DEMAGOGUE_EXECUTION_THRESHOLD, PROVOCATEUR_COPIES_NIGHT_INFORMATION,
        POTENTIAL_ACTUAL_ACTION_DENOMINATOR, POTENTIAL_ACCURACY_DENOMINATOR, POTENTIAL_MUTATION_DENOMINATOR);
    public static List<RoleRuleSetting<?>> all() { return ALL; }
    public static RoleRuleConfig defaults() {
        var values = new java.util.LinkedHashMap<String, String>();
        for (var setting : ALL) values.put(setting.id(), format(setting));
        return new RoleRuleConfig(values);
    }
    private static <T> String format(RoleRuleSetting<T> setting) { return setting.format(setting.standardValue()); }

    private static RoleRuleSetting<Integer> integer(String id, String owner, int standard,
            boolean zeroIsAutomatic, String negativeIssue,
            BiFunction<Integer, net.methanium.veiled.game.content.role.roster.model.RosterConfiguration, Integer> resolver,
            RoleRuleFeasibility<Integer> feasibility) {
        return new RoleRuleSetting<>(id, owner, GameSettingType.INTEGER, Integer.class, standard,
            Integer::parseInt, Object::toString,
            value -> value < 0 ? List.of(issue(negativeIssue, id, value)) : List.of(),
            value -> zeroIsAutomatic && value == 0, resolver, feasibility,
            RoleRuleDisclosure.PUBLIC_ROSTER_RULE);
    }
    private static RoleRuleSetting<Boolean> bool(String id, String owner, boolean standard) {
        return new RoleRuleSetting<>(id, owner, GameSettingType.BOOLEAN, Boolean.class, standard,
            raw -> { if (raw.equalsIgnoreCase("true")) return true; if (raw.equalsIgnoreCase("false")) return false; throw new IllegalArgumentException("Expected true or false"); },
            Object::toString, value -> List.of(), value -> false, (value, roster) -> value,
            (value, context) -> List.of(), RoleRuleDisclosure.PUBLIC_ROSTER_RULE);
    }
    private static RoleRuleFeasibility<Integer> none() { return (value, context) -> List.of(); }
    private static RoleRuleSetting<Integer> positive(String id, String owner, int standard) {
        return new RoleRuleSetting<>(id, owner, GameSettingType.INTEGER, Integer.class, standard,
            Integer::parseInt, Object::toString,
            value -> value < 1 ? List.of(issue("potential_probability_positive", id, value)) : List.of(),
            value -> false, (value, roster) -> value, none(), RoleRuleDisclosure.PUBLIC_ROSTER_RULE);
    }
    private static ConfigValidationIssue issue(String code, String setting, Object... args) {
        return new ConfigValidationIssue(code, setting, java.util.Arrays.stream(args).map(Object::toString).toArray(String[]::new));
    }
}
