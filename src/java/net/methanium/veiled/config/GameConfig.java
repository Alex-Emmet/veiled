package net.methanium.veiled.config;

public record GameConfig(
    long morningTicks,
    long freeDayTicks,

    long meetingPositioningTicks,
    long meetingTicks,
    long postNominationMinimumTicks,
    long voterTurnTicks,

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
    long nightResolutionPromptTicks
) {
    public GameConfig(
        long morningTicks, long freeDayTicks, long meetingPositioningTicks,
        long meetingTicks, long postNominationMinimumTicks, long voterTurnTicks,
        long eveningTicks, long returnHomeTicks, long nightMinimumTicks,
        long nightMaximumTicks, long positionGraceTicks, long positionPullTicks,
        double pullStrength, int configuredExecutionSlots, int deadYesVoteLimit,
        int instigatorSafeClaimCount, long gameEndTicks
    ) {
        this(morningTicks, freeDayTicks, meetingPositioningTicks, meetingTicks,
            postNominationMinimumTicks, voterTurnTicks, eveningTicks, returnHomeTicks,
            nightMinimumTicks, nightMaximumTicks, positionGraceTicks, positionPullTicks,
            pullStrength, configuredExecutionSlots, deadYesVoteLimit, instigatorSafeClaimCount,
            gameEndTicks, 20, voterTurnTicks, 100);
    }

    public GameConfig(long morningTicks, long freeDayTicks, long meetingPositioningTicks,
            long meetingTicks, long postNominationMinimumTicks, long voterTurnTicks,
            long eveningTicks, long returnHomeTicks, long nightMinimumTicks,
            long nightMaximumTicks, long positionGraceTicks, long positionPullTicks,
            double pullStrength, int configuredExecutionSlots, int deadYesVoteLimit,
            int instigatorSafeClaimCount, long gameEndTicks, long nominationDelayTicks,
            long executionIntervalTicks) {
        this(morningTicks, freeDayTicks, meetingPositioningTicks, meetingTicks,
            postNominationMinimumTicks, voterTurnTicks, eveningTicks, returnHomeTicks,
            nightMinimumTicks, nightMaximumTicks, positionGraceTicks, positionPullTicks,
            pullStrength, configuredExecutionSlots, deadYesVoteLimit, instigatorSafeClaimCount,
            gameEndTicks, nominationDelayTicks, executionIntervalTicks, 100);
    }
}
