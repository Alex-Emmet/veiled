package net.methanium.veiled.config;

public record GameConfig(
    long morningTicks,
    long freeDayTicks,

    long meetingPositioningTicks,
    long meetingTicks,
    long postNominationMinimumTicks,
    long voterTurnMinTicks,
    long voterTurnMaxTicks,

    long eveningTicks,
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
    long executionIntervalTicks,
    long nightResolutionPromptTicks,
    double shabalothReviveChance,
    double mayorRedirectChance
) {
    public GameConfig(
        long morningTicks, long freeDayTicks, long meetingPositioningTicks,
        long meetingTicks, long postNominationMinimumTicks,
        long voterTurnMinTicks, long voterTurnMaxTicks,
        long eveningTicks, long returnHomeTicks, long nightMinimumTicks,
        long nightMaximumTicks, long positionGraceTicks, long positionPullTicks,
        double pullStrength, int configuredExecutionSlots, int deadYesVoteLimit,
        int instigatorSafeClaimCount, long gameEndTicks
    ) {
        this(morningTicks, freeDayTicks, meetingPositioningTicks, meetingTicks,
            postNominationMinimumTicks, voterTurnMinTicks, voterTurnMaxTicks,
            eveningTicks, returnHomeTicks,
            nightMinimumTicks, nightMaximumTicks, positionGraceTicks, positionPullTicks,
            pullStrength, configuredExecutionSlots, deadYesVoteLimit, instigatorSafeClaimCount,
            gameEndTicks, VeiledTicks.seconds(30), voterTurnMinTicks, 100, 0.5, 0.5);
    }

    public GameConfig(long morningTicks, long freeDayTicks, long meetingPositioningTicks,
            long meetingTicks, long postNominationMinimumTicks,
            long voterTurnMinTicks, long voterTurnMaxTicks,
            long eveningTicks, long returnHomeTicks, long nightMinimumTicks,
            long nightMaximumTicks, long positionGraceTicks, long positionPullTicks,
            double pullStrength, int configuredExecutionSlots, int deadYesVoteLimit,
            int instigatorSafeClaimCount, long gameEndTicks, long nominationDelayTicks,
            long executionIntervalTicks) {
        this(morningTicks, freeDayTicks, meetingPositioningTicks, meetingTicks,
            postNominationMinimumTicks, voterTurnMinTicks, voterTurnMaxTicks,
            eveningTicks, returnHomeTicks,
            nightMinimumTicks, nightMaximumTicks, positionGraceTicks, positionPullTicks,
            pullStrength, configuredExecutionSlots, deadYesVoteLimit, instigatorSafeClaimCount,
            gameEndTicks, nominationDelayTicks, executionIntervalTicks, 100, 0.5, 0.5);
    }
}
