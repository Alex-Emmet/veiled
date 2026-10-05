package net.methanium.veiled.config;

public final class GameConfigOverridesBuilder {
    public Long morningTicks, freeDayTicks, meetingPositioningTicks, meetingTicks, postNominationMinimumTicks;
    public Long voterTurnMinTicks, voterTurnMaxTicks, voterTurnStepTicks, returnHomeTicks, nightMinimumTicks;
    public Long positionCorrectionGraceTicks, positionPullTicks;
    public Double pullStrength;
    public Integer configuredExecutionSlots, deadYesVoteLimit;
    public Long gameEndTicks, nominationDelayTicks, executionPositioningTicks, executionIntervalTicks;
    public Long triggeredPromptTimeoutTicks, eventSplashTicks, votingPopupTicks, actionRejectedPopupTicks;
    public Integer maxNominationsByPlayer, maxNominationsOfPlayer, maxEarlyEndCallsByPlayer;
    public Long earlyEndVoteTicks;
    public Integer generalDayNumber;
    public Double defenderVoiceGain;
    public Integer hitmanTargetListLength, hunterTrophyThreshold, devourerWinThreshold;
    public Integer plagueInfectionInterval, martyrStartDay, demagogueExecutionThreshold;
    public Boolean hitmanPublicTargetList, hitmanShowProgress, plagueSpreadBothDirections, provocateurCopiesNightInformation;

    public static GameConfigOverridesBuilder from(GameConfigOverrides source) {
        if (source == null) source = GameConfigOverrides.none();
        var b = new GameConfigOverridesBuilder();
        b.morningTicks = source.morningTicks(); b.freeDayTicks = source.freeDayTicks();
        b.meetingPositioningTicks = source.meetingPositioningTicks(); b.meetingTicks = source.meetingTicks();
        b.postNominationMinimumTicks = source.postNominationMinimumTicks();
        b.voterTurnMinTicks = source.voterTurnMinTicks(); b.voterTurnMaxTicks = source.voterTurnMaxTicks();
        b.voterTurnStepTicks = source.voterTurnStepTicks(); b.returnHomeTicks = source.returnHomeTicks();
        b.nightMinimumTicks = source.nightMinimumTicks(); b.positionCorrectionGraceTicks = source.positionCorrectionGraceTicks();
        b.positionPullTicks = source.positionPullTicks(); b.pullStrength = source.pullStrength();
        b.configuredExecutionSlots = source.configuredExecutionSlots(); b.deadYesVoteLimit = source.deadYesVoteLimit();
        b.gameEndTicks = source.gameEndTicks(); b.nominationDelayTicks = source.nominationDelayTicks();
        b.executionPositioningTicks = source.executionPositioningTicks(); b.executionIntervalTicks = source.executionIntervalTicks();
        b.triggeredPromptTimeoutTicks = source.triggeredPromptTimeoutTicks(); b.eventSplashTicks = source.eventSplashTicks();
        b.votingPopupTicks = source.votingPopupTicks(); b.actionRejectedPopupTicks = source.actionRejectedPopupTicks();
        b.maxNominationsByPlayer = source.maxNominationsByPlayer();
        b.maxNominationsOfPlayer = source.maxNominationsOfPlayer();
        b.maxEarlyEndCallsByPlayer = source.maxEarlyEndCallsByPlayer();
        b.earlyEndVoteTicks = source.earlyEndVoteTicks();
        b.generalDayNumber = source.generalDayNumber();
        b.defenderVoiceGain = source.defenderVoiceGain();
        b.hitmanTargetListLength = source.hitmanTargetListLength();
        b.hitmanPublicTargetList = source.hitmanPublicTargetList();
        b.hitmanShowProgress = source.hitmanShowProgress();
        b.hunterTrophyThreshold = source.hunterTrophyThreshold();
        b.devourerWinThreshold = source.devourerWinThreshold();
        b.plagueInfectionInterval = source.plagueInfectionInterval();
        b.plagueSpreadBothDirections = source.plagueSpreadBothDirections();
        b.martyrStartDay = source.martyrStartDay();
        b.demagogueExecutionThreshold = source.demagogueExecutionThreshold();
        b.provocateurCopiesNightInformation = source.provocateurCopiesNightInformation();
        return b;
    }

    public GameConfigOverrides build() {
        return new GameConfigOverrides(morningTicks, freeDayTicks, meetingPositioningTicks, meetingTicks,
            postNominationMinimumTicks, voterTurnMinTicks, voterTurnMaxTicks, voterTurnStepTicks, returnHomeTicks,
            nightMinimumTicks, positionCorrectionGraceTicks, positionPullTicks, pullStrength, configuredExecutionSlots,
            deadYesVoteLimit, gameEndTicks, nominationDelayTicks, executionPositioningTicks, executionIntervalTicks,
            triggeredPromptTimeoutTicks, eventSplashTicks, votingPopupTicks, actionRejectedPopupTicks,
            maxNominationsByPlayer, maxNominationsOfPlayer, maxEarlyEndCallsByPlayer, earlyEndVoteTicks, generalDayNumber,
            defenderVoiceGain, hitmanTargetListLength, hitmanPublicTargetList, hitmanShowProgress,
            hunterTrophyThreshold, devourerWinThreshold, plagueInfectionInterval, plagueSpreadBothDirections,
            martyrStartDay, demagogueExecutionThreshold, provocateurCopiesNightInformation);
    }
}
