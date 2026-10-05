package net.methanium.veiled.config;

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
        if (config.morningTicks() < 0 || config.freeDayTicks() < 0 || config.meetingPositioningTicks() < 0
            || config.meetingTicks() < 0 || config.postNominationMinimumTicks() < 0
            || config.voterTurnMinTicks() < 0 || config.voterTurnMaxTicks() < 0 || config.returnHomeTicks() < 0
            || config.nightMinimumTicks() < 0 || config.positionCorrectionGraceTicks() < 0 || config.positionPullTicks() < 0
            || config.gameEndTicks() < 0 || config.nominationDelayTicks() < 0 || config.executionPositioningTicks() < 0
            || config.executionIntervalTicks() < 0 || config.triggeredPromptTimeoutTicks() < 0
            || config.eventSplashTicks() < 0 || config.votingPopupTicks() < 0 || config.actionRejectedPopupTicks() < 0)
            issues.add(new ConfigValidationIssue("negative_duration"));
        if (config.voterTurnMinTicks() > config.voterTurnMaxTicks()) issues.add(new ConfigValidationIssue("voter_min_above_max"));
        if (config.voterTurnStepTicks() <= 0) issues.add(new ConfigValidationIssue("voter_step_not_positive"));
        if (config.voterTurnMinTicks() < config.voterTurnStepTicks()) issues.add(new ConfigValidationIssue("voter_min_below_step"));
        if (config.voterTurnStepTicks() > 0 && (config.voterTurnMinTicks() % config.voterTurnStepTicks() != 0
            || config.voterTurnMaxTicks() % config.voterTurnStepTicks() != 0))
            issues.add(new ConfigValidationIssue("voter_bounds_not_multiples"));
        if (!Double.isFinite(config.pullStrength()) || config.pullStrength() < 0)
            issues.add(new ConfigValidationIssue("pull_strength_invalid"));
        if (config.configuredExecutionSlots() < 1) issues.add(new ConfigValidationIssue("execution_slots_not_positive"));
        if (config.deadYesVoteLimit() < 0) issues.add(new ConfigValidationIssue("dead_yes_votes_negative"));
        if (config.maxNominationsByPlayer() < 1) issues.add(new ConfigValidationIssue("nominator_limit_not_positive"));
        if (config.maxNominationsOfPlayer() < 1) issues.add(new ConfigValidationIssue("nominee_limit_not_positive"));
        if (config.maxEarlyEndCallsByPlayer() < 1) issues.add(new ConfigValidationIssue("early_end_limit_not_positive"));
        if (config.earlyEndVoteTicks() <= 0) issues.add(new ConfigValidationIssue("early_end_duration_not_positive"));
        if (config.generalDayNumber() < 0) issues.add(new ConfigValidationIssue("general_day_negative"));
        if (!Double.isFinite(config.defenderVoiceGain()) || config.defenderVoiceGain() < 1.0D)
            issues.add(new ConfigValidationIssue("defender_voice_gain_below_unity"));
        if (config.hitmanTargetListLength() < 0) issues.add(new ConfigValidationIssue("hitman_length_negative"));
        if (config.hunterTrophyThreshold() < 0) issues.add(new ConfigValidationIssue("hunter_threshold_negative"));
        if (config.devourerWinThreshold() < 0) issues.add(new ConfigValidationIssue("devourer_threshold_negative"));
        if (config.plagueInfectionInterval() < 0) issues.add(new ConfigValidationIssue("plague_interval_negative"));
        if (config.martyrStartDay() < 0) issues.add(new ConfigValidationIssue("martyr_day_negative"));
        if (config.demagogueExecutionThreshold() < 0) issues.add(new ConfigValidationIssue("demagogue_threshold_negative"));
        return List.copyOf(issues);
    }
}
