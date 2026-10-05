package net.methanium.veiled.config;

public record GameConfigOverrides(
    Long morningTicks, Long freeDayTicks, Long meetingPositioningTicks, Long meetingTicks,
    Long postNominationMinimumTicks, Long voterTurnMinTicks, Long voterTurnMaxTicks, Long voterTurnStepTicks,
    Long returnHomeTicks, Long nightMinimumTicks, Long positionCorrectionGraceTicks, Long positionPullTicks,
    Double pullStrength, Integer configuredExecutionSlots, Integer deadYesVoteLimit,
    Long gameEndTicks, Long nominationDelayTicks, Long executionPositioningTicks,
    Long executionIntervalTicks, Long triggeredPromptTimeoutTicks, Long eventSplashTicks,
    Long votingPopupTicks, Long actionRejectedPopupTicks,
    Integer maxNominationsByPlayer, Integer maxNominationsOfPlayer, Integer maxEarlyEndCallsByPlayer,
    Long earlyEndVoteTicks,
    Integer generalDayNumber,
    Double defenderVoiceGain,
    Integer hitmanTargetListLength, Boolean hitmanPublicTargetList, Boolean hitmanShowProgress,
    Integer hunterTrophyThreshold, Integer devourerWinThreshold, Integer plagueInfectionInterval,
    Boolean plagueSpreadBothDirections, Integer martyrStartDay, Integer demagogueExecutionThreshold,
    Boolean provocateurCopiesNightInformation
) {
    public static GameConfigOverrides none() {
        return new GameConfigOverrides(null, null, null, null, null, null, null, null, null, null,
            null, null, null, null, null, null, null, null, null, null, null, null, null, null, null, null, null, null, null,
            null, null, null, null, null, null, null, null, null, null);
    }

    public static GameConfigOverrides all(GameConfig config) {
        return new GameConfigOverrides(config.morningTicks(), config.freeDayTicks(),
            config.meetingPositioningTicks(), config.meetingTicks(), config.postNominationMinimumTicks(),
            config.voterTurnMinTicks(), config.voterTurnMaxTicks(), config.voterTurnStepTicks(), config.returnHomeTicks(),
            config.nightMinimumTicks(), config.positionCorrectionGraceTicks(), config.positionPullTicks(),
            config.pullStrength(), config.configuredExecutionSlots(), config.deadYesVoteLimit(),
            config.gameEndTicks(), config.nominationDelayTicks(), config.executionPositioningTicks(),
            config.executionIntervalTicks(), config.triggeredPromptTimeoutTicks(), config.eventSplashTicks(),
            config.votingPopupTicks(), config.actionRejectedPopupTicks(), config.maxNominationsByPlayer(),
            config.maxNominationsOfPlayer(), config.maxEarlyEndCallsByPlayer(), config.earlyEndVoteTicks(), config.generalDayNumber(),
            config.defenderVoiceGain(), config.hitmanTargetListLength(), config.hitmanPublicTargetList(),
            config.hitmanShowProgress(), config.hunterTrophyThreshold(), config.devourerWinThreshold(),
            config.plagueInfectionInterval(), config.plagueSpreadBothDirections(), config.martyrStartDay(),
            config.demagogueExecutionThreshold(), config.provocateurCopiesNightInformation());
    }
}
