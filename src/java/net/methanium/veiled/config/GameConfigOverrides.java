package net.methanium.veiled.config;

public record GameConfigOverrides(
    Long morningTicks, Long freeDayTicks, Long meetingPositioningTicks, Long meetingTicks,
    Long postNominationMinimumTicks, Long voterTurnMinTicks, Long voterTurnMaxTicks,
    Long returnHomeTicks, Long nightMinimumTicks, Long positionGraceTicks, Long positionPullTicks,
    Double pullStrength, Integer configuredExecutionSlots, Integer deadYesVoteLimit,
    Long gameEndTicks, Long nominationDelayTicks, Long executionPositioningTicks,
    Long executionIntervalTicks, Long nightResolutionPromptTicks, Long eventSplashTicks
) {
    public static GameConfigOverrides none() {
        return new GameConfigOverrides(null, null, null, null, null, null, null, null, null, null,
            null, null, null, null, null, null, null, null, null, null);
    }

    public static GameConfigOverrides all(GameConfig config) {
        return new GameConfigOverrides(config.morningTicks(), config.freeDayTicks(),
            config.meetingPositioningTicks(), config.meetingTicks(), config.postNominationMinimumTicks(),
            config.voterTurnMinTicks(), config.voterTurnMaxTicks(), config.returnHomeTicks(),
            config.nightMinimumTicks(), config.positionGraceTicks(), config.positionPullTicks(),
            config.pullStrength(), config.configuredExecutionSlots(), config.deadYesVoteLimit(),
            config.gameEndTicks(), config.nominationDelayTicks(), config.executionPositioningTicks(),
            config.executionIntervalTicks(), config.nightResolutionPromptTicks(), config.eventSplashTicks());
    }
}
