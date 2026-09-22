package net.methanium.veiled.config;

import java.util.ArrayList;
import java.util.List;

public final class ConfigValidator {
    private ConfigValidator() {}

    public static void validate(WaitingConfig waiting) {
        List<String> errors = errors(waiting);
        if (!errors.isEmpty()) throw new IllegalArgumentException(String.join("\n", errors));
    }

    public static List<String> errors(WaitingConfig waiting) {
        if (waiting == null || waiting.gameConfig() == null) return List.of("Game configuration is missing");
        GameConfig config = waiting.gameConfig();
        List<String> errors = new ArrayList<>();
        if (waiting.mapId() == null || waiting.mapId().isBlank()) errors.add("Map ID is missing");
        if (waiting.presetId() == null || waiting.presetId().isBlank()) errors.add("Preset ID is missing");
        if (config.morningTicks() < 0 || config.freeDayTicks() < 0 || config.meetingPositioningTicks() < 0
                || config.meetingTicks() < 0 || config.postNominationMinimumTicks() < 0
                || config.voterTurnMinTicks() < 0 || config.voterTurnMaxTicks() < 0
                || config.returnHomeTicks() < 0
                || config.nightMinimumTicks() < 0 || config.nightMaximumTicks() < 0
                || config.positionGraceTicks() < 0 || config.positionPullTicks() < 0
                || config.gameEndTicks() < 0 || config.nominationDelayTicks() < 0
                || config.executionPositioningTicks() < 0 || config.executionIntervalTicks() < 0
                || config.nightResolutionPromptTicks() < 0 || config.eventSplashTicks() < 0) {
            errors.add("Tick durations must be non-negative");
        }
        if (config.nightMinimumTicks() > config.nightMaximumTicks()) errors.add("Night minimum exceeds maximum");
        if (config.voterTurnMinTicks() > config.voterTurnMaxTicks()) {
            errors.add("Voter turn minimum exceeds maximum");
        }
        if (config.voterTurnMinTicks() < 100 || config.voterTurnMaxTicks() > 200) {
            errors.add("Voter turn duration must be between 100 and 200 ticks");
        }
        if (config.voterTurnMinTicks() % 5 != 0 || config.voterTurnMaxTicks() % 5 != 0) {
            errors.add("Voter turn durations must be multiples of 5 ticks");
        }
        if (!Double.isFinite(config.pullStrength()) || config.pullStrength() < 0) {
            errors.add("Position pull strength must be non-negative");
        }
        if (!Double.isFinite(config.shabalothReviveChance())
                || config.shabalothReviveChance() < 0 || config.shabalothReviveChance() > 1) {
            errors.add("Shabaloth revive chance must be between 0 and 1");
        }
        if (!Double.isFinite(config.mayorRedirectChance())
                || config.mayorRedirectChance() < 0 || config.mayorRedirectChance() > 1) {
            errors.add("Mayor redirect chance must be between 0 and 1");
        }
        if (config.configuredExecutionSlots() < 1) errors.add("Execution slots must be at least one");
        if (config.deadYesVoteLimit() < 0) errors.add("Dead YES vote limit must be non-negative");
        if (config.instigatorSafeClaimCount() < 0) errors.add("Safe claim count must be non-negative");
        return List.copyOf(errors);
    }
}
