package net.methanium.veiled.config;

import net.methanium.veiled.config.role.RoleRuleConfig;

public record GameConfig(
    long morningTicks,
    long freeDayTicks,
    long meetingPositioningTicks,
    long meetingTicks,
    long postNominationMinimumTicks,
    long nominationReturnToSeatsTicks,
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
    double defenderVoiceGain,
    RoleRuleConfig roleRules
) {
    public GameConfig {
        if (roleRules == null) roleRules = defaultRoleRules();
    }

    public GameConfig(long morningTicks, long freeDayTicks, long meetingPositioningTicks, long meetingTicks,
            long postNominationMinimumTicks, long voterTurnMinTicks, long voterTurnMaxTicks, long voterTurnStepTicks,
            long returnHomeTicks, long nightMinimumTicks, long positionCorrectionGraceTicks, long positionPullTicks,
            double pullStrength, int configuredExecutionSlots, int deadYesVoteLimit, long gameEndTicks,
            long nominationDelayTicks, long executionPositioningTicks, long executionIntervalTicks,
            long triggeredPromptTimeoutTicks, long eventSplashTicks, long votingPopupTicks, long actionRejectedPopupTicks,
            int maxNominationsByPlayer, int maxNominationsOfPlayer, int maxEarlyEndCallsByPlayer, long earlyEndVoteTicks,
            double defenderVoiceGain, RoleRuleConfig roleRules) {
        this(morningTicks, freeDayTicks, meetingPositioningTicks, meetingTicks, postNominationMinimumTicks,
            net.methanium.veiled.config.VeiledTicks.seconds(20), voterTurnMinTicks, voterTurnMaxTicks,
            voterTurnStepTicks, returnHomeTicks, nightMinimumTicks, positionCorrectionGraceTicks, positionPullTicks,
            pullStrength, configuredExecutionSlots, deadYesVoteLimit, gameEndTicks, nominationDelayTicks,
            executionPositioningTicks, executionIntervalTicks, triggeredPromptTimeoutTicks, eventSplashTicks,
            votingPopupTicks, actionRejectedPopupTicks, maxNominationsByPlayer, maxNominationsOfPlayer,
            maxEarlyEndCallsByPlayer, earlyEndVoteTicks, defenderVoiceGain, roleRules);
    }

    @Deprecated
    public GameConfig(long morningTicks, long freeDayTicks, long meetingPositioningTicks, long meetingTicks,
            long postNominationMinimumTicks, long voterTurnMinTicks, long voterTurnMaxTicks, long returnHomeTicks,
            long nightMinimumTicks, long oldGraceTicks, long positionPullTicks, double pullStrength,
            int configuredExecutionSlots, int deadYesVoteLimit, long gameEndTicks, long nominationDelayTicks,
            long executionPositioningTicks, long executionIntervalTicks, long oldPromptTimeoutTicks,
            long eventSplashTicks) {
        this(morningTicks, freeDayTicks, meetingPositioningTicks, meetingTicks, postNominationMinimumTicks,
            voterTurnMinTicks, voterTurnMaxTicks, 5, returnHomeTicks, nightMinimumTicks, oldGraceTicks, positionPullTicks,
            pullStrength, configuredExecutionSlots, deadYesVoteLimit, gameEndTicks, nominationDelayTicks,
            executionPositioningTicks, executionIntervalTicks, oldPromptTimeoutTicks, eventSplashTicks,
            net.methanium.veiled.config.VeiledTicks.seconds(1), net.methanium.veiled.config.VeiledTicks.seconds(2),
            3, 3, 1, net.methanium.veiled.config.VeiledTicks.seconds(5), 0, 1.0D);
    }

    public GameConfig(long morningTicks, long freeDayTicks, long meetingPositioningTicks, long meetingTicks,
            long postNominationMinimumTicks, long voterTurnMinTicks, long voterTurnMaxTicks, long voterTurnStepTicks,
            long returnHomeTicks, long nightMinimumTicks, long positionCorrectionGraceTicks, long positionPullTicks,
            double pullStrength, int configuredExecutionSlots, int deadYesVoteLimit, long gameEndTicks,
            long nominationDelayTicks, long executionPositioningTicks, long executionIntervalTicks,
            long triggeredPromptTimeoutTicks, long eventSplashTicks, long votingPopupTicks, long actionRejectedPopupTicks,
            int maxNominationsByPlayer, int maxNominationsOfPlayer, int maxEarlyEndCallsByPlayer, long earlyEndVoteTicks,
            int generalDayNumber, double defenderVoiceGain, int hitmanTargetListLength, boolean hitmanPublicTargetList,
            boolean hitmanShowProgress, int hunterTrophyThreshold, int devourerWinThreshold, int plagueInfectionInterval,
            boolean plagueSpreadBothDirections, int martyrStartDay, int demagogueExecutionThreshold,
            boolean provocateurCopiesNightInformation) {
        this(morningTicks, freeDayTicks, meetingPositioningTicks, meetingTicks, postNominationMinimumTicks, net.methanium.veiled.config.VeiledTicks.seconds(20),
            voterTurnMinTicks, voterTurnMaxTicks, voterTurnStepTicks, returnHomeTicks, nightMinimumTicks,
            positionCorrectionGraceTicks, positionPullTicks, pullStrength, configuredExecutionSlots, deadYesVoteLimit,
            gameEndTicks, nominationDelayTicks, executionPositioningTicks, executionIntervalTicks,
            triggeredPromptTimeoutTicks, eventSplashTicks, votingPopupTicks, actionRejectedPopupTicks,
            maxNominationsByPlayer, maxNominationsOfPlayer, maxEarlyEndCallsByPlayer, earlyEndVoteTicks,
            defenderVoiceGain, roleRules(generalDayNumber, hitmanTargetListLength, hitmanPublicTargetList,
                hitmanShowProgress, hunterTrophyThreshold, devourerWinThreshold, plagueInfectionInterval,
                plagueSpreadBothDirections, martyrStartDay, demagogueExecutionThreshold, provocateurCopiesNightInformation));
    }

    private static RoleRuleConfig defaultRoleRules() {
        return net.methanium.veiled.config.role.CoreRoleRuleSettings.defaults();
    }

    private static RoleRuleConfig roleRules(int generalDayNumber, int hitmanTargetListLength,
            boolean hitmanPublicTargetList, boolean hitmanShowProgress, int hunterTrophyThreshold,
            int devourerWinThreshold, int plagueInfectionInterval, boolean plagueSpreadBothDirections,
            int martyrStartDay, int demagogueExecutionThreshold, boolean provocateurCopiesNightInformation) {
        return new RoleRuleConfig(java.util.Map.ofEntries(
            java.util.Map.entry("generalDayNumber", Integer.toString(generalDayNumber)),
            java.util.Map.entry("hitmanTargetListLength", Integer.toString(hitmanTargetListLength)),
            java.util.Map.entry("hitmanPublicTargetList", Boolean.toString(hitmanPublicTargetList)),
            java.util.Map.entry("hitmanShowProgress", Boolean.toString(hitmanShowProgress)),
            java.util.Map.entry("hunterTrophyThreshold", Integer.toString(hunterTrophyThreshold)),
            java.util.Map.entry("devourerWinThreshold", Integer.toString(devourerWinThreshold)),
            java.util.Map.entry("plagueInfectionInterval", Integer.toString(plagueInfectionInterval)),
            java.util.Map.entry("plagueSpreadBothDirections", Boolean.toString(plagueSpreadBothDirections)),
            java.util.Map.entry("martyrStartDay", Integer.toString(martyrStartDay)),
            java.util.Map.entry("demagogueExecutionThreshold", Integer.toString(demagogueExecutionThreshold)),
            java.util.Map.entry("provocateurCopiesNightInformation", Boolean.toString(provocateurCopiesNightInformation))));
    }

    private int integerRule(String id) { String value = roleRules.raw(id); return value == null ? 0 : Integer.parseInt(value); }
    private boolean booleanRule(String id) { String value = roleRules.raw(id); return value == null ? id.equals("hitmanShowProgress") || id.equals("provocateurCopiesNightInformation") : Boolean.parseBoolean(value); }
    public int generalDayNumber() { return integerRule("generalDayNumber"); }
    public int hitmanTargetListLength() { return integerRule("hitmanTargetListLength"); }
    public boolean hitmanPublicTargetList() { return booleanRule("hitmanPublicTargetList"); }
    public boolean hitmanShowProgress() { return booleanRule("hitmanShowProgress"); }
    public int hunterTrophyThreshold() { return integerRule("hunterTrophyThreshold"); }
    public int devourerWinThreshold() { return integerRule("devourerWinThreshold"); }
    public int plagueInfectionInterval() { return integerRule("plagueInfectionInterval"); }
    public boolean plagueSpreadBothDirections() { return booleanRule("plagueSpreadBothDirections"); }
    public int martyrStartDay() { return integerRule("martyrStartDay"); }
    public int demagogueExecutionThreshold() { return integerRule("demagogueExecutionThreshold"); }
    public boolean provocateurCopiesNightInformation() { return booleanRule("provocateurCopiesNightInformation"); }
    public GameConfig(long morningTicks, long freeDayTicks, long meetingPositioningTicks, long meetingTicks,
            long postNominationMinimumTicks, long voterTurnMinTicks, long voterTurnMaxTicks, long voterTurnStepTicks,
            long returnHomeTicks, long nightMinimumTicks, long positionCorrectionGraceTicks, long positionPullTicks,
            double pullStrength, int configuredExecutionSlots, int deadYesVoteLimit, long gameEndTicks,
            long nominationDelayTicks, long executionPositioningTicks, long executionIntervalTicks,
            long triggeredPromptTimeoutTicks, long eventSplashTicks, long votingPopupTicks,
            long actionRejectedPopupTicks, int maxNominationsByPlayer, int maxNominationsOfPlayer,
            int maxEarlyEndCallsByPlayer, long earlyEndVoteTicks, int generalDayNumber, double defenderVoiceGain) {
        this(morningTicks, freeDayTicks, meetingPositioningTicks, meetingTicks, postNominationMinimumTicks,
            voterTurnMinTicks, voterTurnMaxTicks, voterTurnStepTicks, returnHomeTicks, nightMinimumTicks,
            positionCorrectionGraceTicks, positionPullTicks, pullStrength, configuredExecutionSlots, deadYesVoteLimit,
            gameEndTicks, nominationDelayTicks, executionPositioningTicks, executionIntervalTicks,
            triggeredPromptTimeoutTicks, eventSplashTicks, votingPopupTicks, actionRejectedPopupTicks,
            maxNominationsByPlayer, maxNominationsOfPlayer, maxEarlyEndCallsByPlayer, earlyEndVoteTicks,
            generalDayNumber, defenderVoiceGain, 0, false, true, 0, 0, 0, false, 0, 0, true);
    }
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
}
