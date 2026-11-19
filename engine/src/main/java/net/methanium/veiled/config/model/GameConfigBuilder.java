package net.methanium.veiled.config.model;

import net.methanium.veiled.config.validation.GameConfigValidator;

public final class GameConfigBuilder {
    public long morningTicks, freeDayTicks, meetingPositioningTicks, meetingTicks, postNominationMinimumTicks;
    public long nominationReturnToSeatsTicks;
    public long voterTurnMinTicks, voterTurnMaxTicks, voterTurnStepTicks, returnHomeTicks, nightMinimumTicks;
    public long positionCorrectionGraceTicks;
    public int configuredExecutionSlots, deadYesVoteLimit;
    public long gameEndTicks, nominationDelayTicks, executionPositioningTicks, executionIntervalTicks;
    public long triggeredPromptTimeoutTicks, eventSplashTicks, votingPopupTicks;
    public int maxNominationsByPlayer, maxNominationsOfPlayer, maxEarlyEndCallsByPlayer;
    public long earlyEndVoteTicks;
    public double defenderVoiceGain;
    public LocatorBarMode locatorBarMode = LocatorBarMode.DOTS;
    public net.methanium.veiled.config.role.RoleRuleConfig roleRules =
        net.methanium.veiled.config.role.CoreRoleRuleSettings.defaults();
    public net.methanium.veiled.game.items.economy.EconomyConfig economy =
        net.methanium.veiled.game.items.economy.EconomyConfig.defaults();
    public MatchEndTiming matchEnd = MatchEndTiming.defaults();
    public MatchEndAudioSettings matchEndAudio = MatchEndAudioSettings.defaults();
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
        b.positionCorrectionGraceTicks = source.positionCorrectionGraceTicks();
        b.configuredExecutionSlots = source.configuredExecutionSlots();
        b.deadYesVoteLimit = source.deadYesVoteLimit(); b.gameEndTicks = source.gameEndTicks();
        b.nominationDelayTicks = source.nominationDelayTicks(); b.executionPositioningTicks = source.executionPositioningTicks();
        b.executionIntervalTicks = source.executionIntervalTicks(); b.triggeredPromptTimeoutTicks = source.triggeredPromptTimeoutTicks();
        b.eventSplashTicks = source.eventSplashTicks(); b.votingPopupTicks = source.votingPopupTicks();
        b.maxNominationsByPlayer = source.maxNominationsByPlayer();
        b.maxNominationsOfPlayer = source.maxNominationsOfPlayer();
        b.maxEarlyEndCallsByPlayer = source.maxEarlyEndCallsByPlayer();
        b.earlyEndVoteTicks = source.earlyEndVoteTicks();
        b.defenderVoiceGain = source.defenderVoiceGain();
        b.locatorBarMode = source.locatorBarMode();
        b.roleRules = source.roleRules();
        b.economy = source.economy();
        b.matchEnd = source.matchEnd();
        b.matchEndAudio = source.matchEndAudio();
        return b;
    }

    public GameConfig build() {
        var timing = new GameConfig.PhaseTiming(morningTicks, freeDayTicks, meetingPositioningTicks, meetingTicks, postNominationMinimumTicks, nominationReturnToSeatsTicks, returnHomeTicks, nightMinimumTicks, positionCorrectionGraceTicks, gameEndTicks, nominationDelayTicks, executionPositioningTicks, executionIntervalTicks, triggeredPromptTimeoutTicks, eventSplashTicks, votingPopupTicks);
        var voting = new GameConfig.VotingPolicy(voterTurnMinTicks, voterTurnMaxTicks, voterTurnStepTicks, configuredExecutionSlots, deadYesVoteLimit, maxNominationsByPlayer, maxNominationsOfPlayer, maxEarlyEndCallsByPlayer, earlyEndVoteTicks);
        var result = new GameConfig(timing, voting, defenderVoiceGain, locatorBarMode, roleRules, economy, matchEnd, matchEndAudio);
        GameConfigValidator.validate(result);
        return result;
    }
}
