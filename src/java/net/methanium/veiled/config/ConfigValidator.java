package net.methanium.veiled.config;

import java.util.ArrayList;
import java.util.List;

public final class ConfigValidator {
    private ConfigValidator() {}

    public static void validate(WaitingConfig waiting) {
        if (waiting == null || waiting.gameConfig() == null) {
            throw new IllegalArgumentException("Game configuration is missing");
        }
        GameConfig config = waiting.gameConfig();
        List<String> errors = new ArrayList<>();
        if (waiting.mapId() == null || waiting.mapId().isBlank()) errors.add("Map ID is missing");
        if (waiting.presetId() == null || waiting.presetId().isBlank()) errors.add("Preset ID is missing");
        if (config.morningTicks() < 0 || config.freeDayTicks() < 0 || config.meetingPositioningTicks() < 0
                || config.meetingTicks() < 0 || config.postNominationMinimumTicks() < 0
                || config.voterTurnTicks() < 0 || config.eveningTicks() < 0 || config.returnHomeTicks() < 0
                || config.nightMinimumTicks() < 0 || config.nightMaximumTicks() < 0
                || config.positionGraceTicks() < 0 || config.positionPullTicks() < 0
                || config.gameEndTicks() < 0 || config.nominationDelayTicks() < 0
                || config.executionIntervalTicks() < 0 || config.nightResolutionPromptTicks() < 0) {
            errors.add("Tick durations must be non-negative");
        }
        if (config.nightMinimumTicks() > config.nightMaximumTicks()) errors.add("Night minimum exceeds maximum");
        if (config.pullStrength() < 0) errors.add("Position pull strength must be non-negative");
        if (config.configuredExecutionSlots() < 1) errors.add("Execution slots must be at least one");
        if (config.deadYesVoteLimit() < 0) errors.add("Dead YES vote limit must be non-negative");
        if (config.instigatorSafeClaimCount() < 0) errors.add("Safe claim count must be non-negative");
        if (!errors.isEmpty()) throw new IllegalArgumentException(String.join("\n", errors));
    }
}
