package net.methanium.veiled.config;

public record GameConfig(
    long morningTicks,
    long freeDayTicks,
    long meetingPositioningTicks,
    long meetingTicks,
    long postNominationMinimumTicks,
    long voterTurnMinTicks,
    long voterTurnMaxTicks,
    long voterTurnStepTicks,
    long returnHomeTicks,
    long nightMinimumTicks,
    long positionCorrectionGraceTicks,
    long positionPullTicks,
    double pullStrength,
    int configuredExecutionSlots,
    int deadYesVoteLimit,
    long gameEndTicks,
    long nominationDelayTicks,
    long executionPositioningTicks,
    long executionIntervalTicks,
    long triggeredPromptTimeoutTicks,
    long eventSplashTicks,
    long votingPopupTicks,
    long actionRejectedPopupTicks,
    int maxNominationsByPlayer,
    int maxNominationsOfPlayer,
    int maxEarlyEndCallsByPlayer,
    long earlyEndVoteTicks,
    int generalDayNumber,
    double defenderVoiceGain
) {
    public GameConfig(long morningTicks, long freeDayTicks, long meetingPositioningTicks, long meetingTicks,
            long postNominationMinimumTicks, long voterTurnMinTicks, long voterTurnMaxTicks, long voterTurnStepTicks,
            long returnHomeTicks, long nightMinimumTicks, long positionCorrectionGraceTicks, long positionPullTicks,
            double pullStrength, int configuredExecutionSlots, int deadYesVoteLimit, long gameEndTicks,
            long nominationDelayTicks, long executionPositioningTicks, long executionIntervalTicks,
            long triggeredPromptTimeoutTicks, long eventSplashTicks, long votingPopupTicks,
            long actionRejectedPopupTicks, int maxNominationsByPlayer, int maxNominationsOfPlayer,
            int maxEarlyEndCallsByPlayer, long earlyEndVoteTicks, int generalDayNumber) {
        this(morningTicks, freeDayTicks, meetingPositioningTicks, meetingTicks, postNominationMinimumTicks,
            voterTurnMinTicks, voterTurnMaxTicks, voterTurnStepTicks, returnHomeTicks, nightMinimumTicks,
            positionCorrectionGraceTicks, positionPullTicks, pullStrength, configuredExecutionSlots,
            deadYesVoteLimit, gameEndTicks, nominationDelayTicks, executionPositioningTicks,
            executionIntervalTicks, triggeredPromptTimeoutTicks, eventSplashTicks, votingPopupTicks,
            actionRejectedPopupTicks, maxNominationsByPlayer, maxNominationsOfPlayer,
            maxEarlyEndCallsByPlayer, earlyEndVoteTicks, generalDayNumber, 1.0D);
    }
    public GameConfig(long morningTicks, long freeDayTicks, long meetingPositioningTicks, long meetingTicks,
            long postNominationMinimumTicks, long voterTurnMinTicks, long voterTurnMaxTicks, long voterTurnStepTicks,
            long returnHomeTicks, long nightMinimumTicks, long positionCorrectionGraceTicks, long positionPullTicks,
            double pullStrength, int configuredExecutionSlots, int deadYesVoteLimit, long gameEndTicks,
            long nominationDelayTicks, long executionPositioningTicks, long executionIntervalTicks,
            long triggeredPromptTimeoutTicks, long eventSplashTicks, long votingPopupTicks,
            long actionRejectedPopupTicks, int maxNominationsByPlayer, int maxNominationsOfPlayer,
            int maxEarlyEndCallsByPlayer, long earlyEndVoteTicks) {
        this(morningTicks, freeDayTicks, meetingPositioningTicks, meetingTicks, postNominationMinimumTicks,
            voterTurnMinTicks, voterTurnMaxTicks, voterTurnStepTicks, returnHomeTicks, nightMinimumTicks,
            positionCorrectionGraceTicks, positionPullTicks, pullStrength, configuredExecutionSlots,
            deadYesVoteLimit, gameEndTicks, nominationDelayTicks, executionPositioningTicks,
            executionIntervalTicks, triggeredPromptTimeoutTicks, eventSplashTicks, votingPopupTicks,
            actionRejectedPopupTicks, maxNominationsByPlayer, maxNominationsOfPlayer,
            maxEarlyEndCallsByPlayer, earlyEndVoteTicks, 0);
    }
    @Deprecated
    public GameConfig(long morningTicks, long freeDayTicks, long meetingPositioningTicks, long meetingTicks,
            long postNominationMinimumTicks, long voterTurnMinTicks, long voterTurnMaxTicks,
            long returnHomeTicks, long nightMinimumTicks, long oldGraceTicks, long positionPullTicks,
            double pullStrength, int configuredExecutionSlots, int deadYesVoteLimit, long gameEndTicks,
            long nominationDelayTicks, long executionPositioningTicks, long executionIntervalTicks,
            long oldPromptTimeoutTicks, long eventSplashTicks) {
        this(morningTicks, freeDayTicks, meetingPositioningTicks, meetingTicks, postNominationMinimumTicks,
            voterTurnMinTicks, voterTurnMaxTicks, 5, returnHomeTicks, nightMinimumTicks, oldGraceTicks,
            positionPullTicks, pullStrength, configuredExecutionSlots, deadYesVoteLimit, gameEndTicks,
            nominationDelayTicks, executionPositioningTicks, executionIntervalTicks, oldPromptTimeoutTicks,
            eventSplashTicks, VeiledTicks.seconds(1), VeiledTicks.seconds(2), 3, 3, 1, VeiledTicks.seconds(5), 0);
    }
}
