package net.methanium.veiled.config;

import net.methanium.veiled.config.role.RoleRuleOverrides;

public record GameConfigOverrides(
    Long morningTicks, Long freeDayTicks, Long meetingPositioningTicks, Long meetingTicks,
    Long postNominationMinimumTicks, Long nominationReturnToSeatsTicks, Long voterTurnMinTicks, Long voterTurnMaxTicks, Long voterTurnStepTicks,
    Long returnHomeTicks, Long nightMinimumTicks, Long positionCorrectionGraceTicks, Long positionPullTicks,
    Double pullStrength, Integer configuredExecutionSlots, Integer deadYesVoteLimit,
    Long gameEndTicks, Long nominationDelayTicks, Long executionPositioningTicks,
    Long executionIntervalTicks, Long triggeredPromptTimeoutTicks, Long eventSplashTicks,
    Long votingPopupTicks, Long actionRejectedPopupTicks,
    Integer maxNominationsByPlayer, Integer maxNominationsOfPlayer, Integer maxEarlyEndCallsByPlayer,
    Long earlyEndVoteTicks,
    Double defenderVoiceGain,
    RoleRuleOverrides roleRules
) {
    public GameConfigOverrides {
        if (roleRules == null) roleRules = RoleRuleOverrides.empty();
    }

    public GameConfigOverrides(Long morningTicks, Long freeDayTicks, Long meetingPositioningTicks, Long meetingTicks,
            Long postNominationMinimumTicks, Long nominationReturnToSeatsTicks, Long voterTurnMinTicks, Long voterTurnMaxTicks, Long voterTurnStepTicks,
            Long returnHomeTicks, Long nightMinimumTicks, Long positionCorrectionGraceTicks, Long positionPullTicks,
            Double pullStrength, Integer configuredExecutionSlots, Integer deadYesVoteLimit, Long gameEndTicks,
            Long nominationDelayTicks, Long executionPositioningTicks, Long executionIntervalTicks,
            Long triggeredPromptTimeoutTicks, Long eventSplashTicks, Long votingPopupTicks, Long actionRejectedPopupTicks,
            Integer maxNominationsByPlayer, Integer maxNominationsOfPlayer, Integer maxEarlyEndCallsByPlayer,
            Long earlyEndVoteTicks, Integer generalDayNumber, Double defenderVoiceGain, Integer hitmanTargetListLength,
            Boolean hitmanPublicTargetList, Boolean hitmanShowProgress, Integer hunterTrophyThreshold,
            Integer devourerWinThreshold, Integer plagueInfectionInterval, Boolean plagueSpreadBothDirections,
            Integer martyrStartDay, Integer demagogueExecutionThreshold, Boolean provocateurCopiesNightInformation) {
        this(morningTicks, freeDayTicks, meetingPositioningTicks, meetingTicks, postNominationMinimumTicks, nominationReturnToSeatsTicks,
            voterTurnMinTicks, voterTurnMaxTicks, voterTurnStepTicks, returnHomeTicks, nightMinimumTicks,
            positionCorrectionGraceTicks, positionPullTicks, pullStrength, configuredExecutionSlots, deadYesVoteLimit,
            gameEndTicks, nominationDelayTicks, executionPositioningTicks, executionIntervalTicks,
            triggeredPromptTimeoutTicks, eventSplashTicks, votingPopupTicks, actionRejectedPopupTicks,
            maxNominationsByPlayer, maxNominationsOfPlayer, maxEarlyEndCallsByPlayer, earlyEndVoteTicks,
            defenderVoiceGain, roleOverrides(generalDayNumber, hitmanTargetListLength, hitmanPublicTargetList,
                hitmanShowProgress, hunterTrophyThreshold, devourerWinThreshold, plagueInfectionInterval,
                plagueSpreadBothDirections, martyrStartDay, demagogueExecutionThreshold, provocateurCopiesNightInformation));
    }

    private static RoleRuleOverrides roleOverrides(Integer generalDayNumber, Integer hitmanTargetListLength,
            Boolean hitmanPublicTargetList, Boolean hitmanShowProgress, Integer hunterTrophyThreshold,
            Integer devourerWinThreshold, Integer plagueInfectionInterval, Boolean plagueSpreadBothDirections,
            Integer martyrStartDay, Integer demagogueExecutionThreshold, Boolean provocateurCopiesNightInformation) {
        var values = new java.util.LinkedHashMap<String, String>();
        put(values, "generalDayNumber", generalDayNumber);
        put(values, "hitmanTargetListLength", hitmanTargetListLength);
        put(values, "hitmanPublicTargetList", hitmanPublicTargetList);
        put(values, "hitmanShowProgress", hitmanShowProgress);
        put(values, "hunterTrophyThreshold", hunterTrophyThreshold);
        put(values, "devourerWinThreshold", devourerWinThreshold);
        put(values, "plagueInfectionInterval", plagueInfectionInterval);
        put(values, "plagueSpreadBothDirections", plagueSpreadBothDirections);
        put(values, "martyrStartDay", martyrStartDay);
        put(values, "demagogueExecutionThreshold", demagogueExecutionThreshold);
        put(values, "provocateurCopiesNightInformation", provocateurCopiesNightInformation);
        return new RoleRuleOverrides(values);
    }

    private static void put(java.util.Map<String, String> values, String id, Object value) {
        if (value != null) values.put(id, value.toString());
    }

    private Integer integerRule(String id) { String value = roleRules.raw(id); return value == null ? null : Integer.valueOf(value); }
    private Boolean booleanRule(String id) { String value = roleRules.raw(id); return value == null ? null : Boolean.valueOf(value); }
    public Integer generalDayNumber() { return integerRule("generalDayNumber"); }
    public Integer hitmanTargetListLength() { return integerRule("hitmanTargetListLength"); }
    public Boolean hitmanPublicTargetList() { return booleanRule("hitmanPublicTargetList"); }
    public Boolean hitmanShowProgress() { return booleanRule("hitmanShowProgress"); }
    public Integer hunterTrophyThreshold() { return integerRule("hunterTrophyThreshold"); }
    public Integer devourerWinThreshold() { return integerRule("devourerWinThreshold"); }
    public Integer plagueInfectionInterval() { return integerRule("plagueInfectionInterval"); }
    public Boolean plagueSpreadBothDirections() { return booleanRule("plagueSpreadBothDirections"); }
    public Integer martyrStartDay() { return integerRule("martyrStartDay"); }
    public Integer demagogueExecutionThreshold() { return integerRule("demagogueExecutionThreshold"); }
    public Boolean provocateurCopiesNightInformation() { return booleanRule("provocateurCopiesNightInformation"); }
    public static GameConfigOverrides none() {
        return new GameConfigOverrides(null, null, null, null, null, null, null, null, null, null,
            null, null, null, null, null, null, null, null, null, null, null, null, null, null, null, null, null, null, null,
            null, null, null, null, null, null, null, null, null, null, null);
    }

    public static GameConfigOverrides all(GameConfig config) {
        return new GameConfigOverrides(config.morningTicks(), config.freeDayTicks(),
            config.meetingPositioningTicks(), config.meetingTicks(), config.postNominationMinimumTicks(),
            config.nominationReturnToSeatsTicks(),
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
