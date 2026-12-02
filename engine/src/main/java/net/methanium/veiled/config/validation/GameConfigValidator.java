package net.methanium.veiled.config.validation;

import net.methanium.veiled.config.model.GameConfig;
import net.methanium.veiled.config.settings.GameSettingCatalog;
import net.methanium.veiled.config.settings.GameSettingType;

import java.util.ArrayList;
import java.util.List;

public final class GameConfigValidator {
    private GameConfigValidator() {}

    public static void validate(GameConfig config) {
        var issues = issues(config);
        if (!issues.isEmpty()) throw new ConfigValidationException(issues);
    }

    public static List<ConfigValidationIssue> issues(GameConfig config) {
        if (config == null) return List.of(new ConfigValidationIssue("missing"));
        List<ConfigValidationIssue> issues = new ArrayList<>();
        for (var setting : GameSettingCatalog.all()) {
            if (setting.type() == GameSettingType.TICKS && ((Number) setting.configuredValue(config)).longValue() < 0)
                issues.add(new ConfigValidationIssue("negative_duration", setting.id()));
        }
        var timing = config.matchEnd();
        if (config.gameEndTicks() >= 0) try {
            var schedule = net.methanium.veiled.game.session.ending.MatchEndSchedule.create(config.gameEndTicks(),
                timing.resultHoldTicks(), timing.titleLeadTicks(), timing.entryGapTicks(), timing.finalHoldTicks(),
                net.methanium.veiled.game.session.ending.MatchEndPresentation.MAX_ENTRIES);
            if (schedule.durationTicks() == Long.MAX_VALUE) throw new ArithmeticException("Open-ended deadline");
        } catch (ArithmeticException invalid) {
            issues.add(new ConfigValidationIssue("match_end_schedule_overflow", "matchEnd"));
        }
        if (config.voterTurnMinTicks() > config.voterTurnMaxTicks()) issues.add(new ConfigValidationIssue("voter_min_above_max", "voterTurnMinTicks"));
        if (config.voterTurnStepTicks() <= 0) issues.add(new ConfigValidationIssue("voter_step_not_positive", "voterTurnStepTicks"));
        if (config.voterTurnMinTicks() < config.voterTurnStepTicks()) issues.add(new ConfigValidationIssue("voter_min_below_step", "voterTurnMinTicks"));
        if (config.voterTurnStepTicks() > 0 && (config.voterTurnMinTicks() % config.voterTurnStepTicks() != 0
            || config.voterTurnMaxTicks() % config.voterTurnStepTicks() != 0))
            issues.add(new ConfigValidationIssue("voter_bounds_not_multiples", "voterTurnStepTicks"));
        if (config.configuredExecutionSlots() < 1) issues.add(new ConfigValidationIssue("execution_slots_not_positive", "configuredExecutionSlots"));
        if (config.deadYesVoteLimit() < 0) issues.add(new ConfigValidationIssue("dead_yes_votes_negative", "deadYesVoteLimit"));
        if (config.maxNominationsByPlayer() < 1) issues.add(new ConfigValidationIssue("nominator_limit_not_positive", "maxNominationsByPlayer"));
        if (config.maxNominationsOfPlayer() < 1) issues.add(new ConfigValidationIssue("nominee_limit_not_positive", "maxNominationsOfPlayer"));
        if (config.maxEarlyEndCallsByPlayer() < 1) issues.add(new ConfigValidationIssue("early_end_limit_not_positive", "maxEarlyEndCallsByPlayer"));
        if (config.earlyEndVoteTicks() <= 0) issues.add(new ConfigValidationIssue("early_end_duration_not_positive", "earlyEndVoteTicks"));
        if (!Double.isFinite(config.defenderVoiceGain()) || config.defenderVoiceGain() < 1.0D)
            issues.add(new ConfigValidationIssue("defender_voice_gain_below_unity", "defenderVoiceGain"));
        for (var setting : net.methanium.veiled.config.role.CoreRoleRuleSettings.all()) {
            addConfiguredRoleIssues(issues, config, setting);
        }
        return List.copyOf(issues);
    }

    private static <T> void addConfiguredRoleIssues(List<ConfigValidationIssue> issues, GameConfig config,
            net.methanium.veiled.config.role.RoleRuleSetting<T> setting) {
        T configured = setting.configuredValue(config.roleRules());
        issues.addAll(setting.validateConfigured(configured));
    }
}
