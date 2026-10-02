package net.methanium.veiled.config;

import java.util.ArrayList;
import java.util.List;

public final class GameConfigValidator {
    private GameConfigValidator() {}

    public static void validate(GameConfig config) {
        List<String> errors = errors(config);
        if (!errors.isEmpty()) throw new IllegalArgumentException(String.join("\n", errors));
    }

    public static List<String> errors(GameConfig config) {
        if (config == null) return List.of("Game configuration is missing");
        List<String> errors = new ArrayList<>();
        if (config.morningTicks() < 0 || config.freeDayTicks() < 0 || config.meetingPositioningTicks() < 0
            || config.meetingTicks() < 0 || config.postNominationMinimumTicks() < 0
            || config.voterTurnMinTicks() < 0 || config.voterTurnMaxTicks() < 0 || config.returnHomeTicks() < 0
            || config.nightMinimumTicks() < 0 || config.positionCorrectionGraceTicks() < 0 || config.positionPullTicks() < 0
            || config.gameEndTicks() < 0 || config.nominationDelayTicks() < 0 || config.executionPositioningTicks() < 0
            || config.executionIntervalTicks() < 0 || config.triggeredPromptTimeoutTicks() < 0
            || config.eventSplashTicks() < 0 || config.votingPopupTicks() < 0 || config.actionRejectedPopupTicks() < 0)
            errors.add("Tick durations must be non-negative");
        if (config.voterTurnMinTicks() > config.voterTurnMaxTicks()) errors.add("Voter turn minimum exceeds maximum");
        if (config.voterTurnStepTicks() <= 0) errors.add("Voter turn step must be positive");
        if (config.voterTurnMinTicks() < config.voterTurnStepTicks()) errors.add("Voter turn minimum must be at least one step");
        if (config.voterTurnStepTicks() > 0 && (config.voterTurnMinTicks() % config.voterTurnStepTicks() != 0
            || config.voterTurnMaxTicks() % config.voterTurnStepTicks() != 0))
            errors.add("Voter turn bounds must be multiples of the voter turn step");
        if (!Double.isFinite(config.pullStrength()) || config.pullStrength() < 0)
            errors.add("Position pull strength must be non-negative");
        if (config.configuredExecutionSlots() < 1) errors.add("Execution slots must be at least one");
        if (config.deadYesVoteLimit() < 0) errors.add("Dead YES vote limit must be non-negative");
        if (config.maxNominationsByPlayer() < 1) errors.add("Nomination limit per nominator must be at least one");
        if (config.maxNominationsOfPlayer() < 1) errors.add("Nomination limit per nominee must be at least one");
        if (config.maxEarlyEndCallsByPlayer() < 1) errors.add("Early-end call limit must be at least one");
        if (config.earlyEndVoteTicks() <= 0) errors.add("Early-end vote duration must be positive");
        if (config.generalDayNumber() < 0) errors.add("generalDayNumber must be 0 or positive");
        return List.copyOf(errors);
    }
}
