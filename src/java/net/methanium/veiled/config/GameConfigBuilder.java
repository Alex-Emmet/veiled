package net.methanium.veiled.config;

public final class GameConfigBuilder {
    public long morningTicks, freeDayTicks, meetingPositioningTicks, meetingTicks, postNominationMinimumTicks;
    public long nominationReturnToSeatsTicks;
    public long voterTurnMinTicks, voterTurnMaxTicks, voterTurnStepTicks, returnHomeTicks, nightMinimumTicks;
    public long positionCorrectionGraceTicks, positionPullTicks;
    public double pullStrength;
    public int configuredExecutionSlots, deadYesVoteLimit;
    public long gameEndTicks, nominationDelayTicks, executionPositioningTicks, executionIntervalTicks;
    public long triggeredPromptTimeoutTicks, eventSplashTicks, votingPopupTicks, actionRejectedPopupTicks;
    public int maxNominationsByPlayer, maxNominationsOfPlayer, maxEarlyEndCallsByPlayer;
    public long earlyEndVoteTicks;
    public double defenderVoiceGain;
    public net.methanium.veiled.config.role.RoleRuleConfig roleRules =
        net.methanium.veiled.config.role.CoreRoleRuleSettings.defaults();
    public void setRoleRule(String id, String raw) { roleRules = roleRules.with(id, raw); }

    public static GameConfigBuilder from(GameConfig source) {
        var b = new GameConfigBuilder();
        b.morningTicks = source.morningTicks(); b.freeDayTicks = source.freeDayTicks();
        b.meetingPositioningTicks = source.meetingPositioningTicks(); b.meetingTicks = source.meetingTicks();
        b.postNominationMinimumTicks = source.postNominationMinimumTicks();
        b.nominationReturnToSeatsTicks = source.nominationReturnToSeatsTicks();
        b.voterTurnMinTicks = source.voterTurnMinTicks(); b.voterTurnMaxTicks = source.voterTurnMaxTicks();
        b.voterTurnStepTicks = source.voterTurnStepTicks(); b.returnHomeTicks = source.returnHomeTicks();
        b.nightMinimumTicks = source.nightMinimumTicks();
        b.positionCorrectionGraceTicks = source.positionCorrectionGraceTicks(); b.positionPullTicks = source.positionPullTicks();
        b.pullStrength = source.pullStrength(); b.configuredExecutionSlots = source.configuredExecutionSlots();
        b.deadYesVoteLimit = source.deadYesVoteLimit(); b.gameEndTicks = source.gameEndTicks();
        b.nominationDelayTicks = source.nominationDelayTicks(); b.executionPositioningTicks = source.executionPositioningTicks();
        b.executionIntervalTicks = source.executionIntervalTicks(); b.triggeredPromptTimeoutTicks = source.triggeredPromptTimeoutTicks();
        b.eventSplashTicks = source.eventSplashTicks(); b.votingPopupTicks = source.votingPopupTicks();
        b.actionRejectedPopupTicks = source.actionRejectedPopupTicks();
        b.maxNominationsByPlayer = source.maxNominationsByPlayer();
        b.maxNominationsOfPlayer = source.maxNominationsOfPlayer();
        b.maxEarlyEndCallsByPlayer = source.maxEarlyEndCallsByPlayer();
        b.earlyEndVoteTicks = source.earlyEndVoteTicks();
        b.defenderVoiceGain = source.defenderVoiceGain();
        b.roleRules = source.roleRules();
        return b;
    }

    public GameConfig build() {
        var result = new GameConfig(morningTicks, freeDayTicks, meetingPositioningTicks, meetingTicks,
            postNominationMinimumTicks, nominationReturnToSeatsTicks, voterTurnMinTicks, voterTurnMaxTicks, voterTurnStepTicks,
            returnHomeTicks, nightMinimumTicks, positionCorrectionGraceTicks, positionPullTicks, pullStrength,
            configuredExecutionSlots, deadYesVoteLimit, gameEndTicks, nominationDelayTicks,
            executionPositioningTicks, executionIntervalTicks, triggeredPromptTimeoutTicks,
            eventSplashTicks, votingPopupTicks, actionRejectedPopupTicks,
            maxNominationsByPlayer, maxNominationsOfPlayer, maxEarlyEndCallsByPlayer, earlyEndVoteTicks,
            defenderVoiceGain, roleRules);
        GameConfigValidator.validate(result);
        return result;
    }
}
