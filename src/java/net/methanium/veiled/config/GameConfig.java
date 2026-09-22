package net.methanium.veiled.config;

public record GameConfig(
    long morningTicks,
    long freeDayTicks,
    long meetingPositioningTicks,
    long meetingTicks,
    long postNominationMinimumTicks,
    long voterTurnMinTicks,
    long voterTurnMaxTicks,
    long returnHomeTicks,
    long nightMinimumTicks,
    long nightMaximumTicks,
    long positionGraceTicks,
    long positionPullTicks,
    double pullStrength,
    int configuredExecutionSlots,
    int deadYesVoteLimit,
    int instigatorSafeClaimCount,
    long gameEndTicks,
    long nominationDelayTicks,
    long executionPositioningTicks,
    long executionIntervalTicks,
    long nightResolutionPromptTicks,
    long eventSplashTicks,
    double shabalothReviveChance,
    double mayorRedirectChance
) {}
