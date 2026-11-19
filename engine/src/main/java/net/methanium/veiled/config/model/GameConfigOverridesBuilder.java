package net.methanium.veiled.config.model;

public final class GameConfigOverridesBuilder {
    public Long morningTicks, freeDayTicks, meetingPositioningTicks, meetingTicks, postNominationMinimumTicks;
    public Long nominationReturnToSeatsTicks;
    public Long voterTurnMinTicks, voterTurnMaxTicks, voterTurnStepTicks, returnHomeTicks, nightMinimumTicks;
    public Long positionCorrectionGraceTicks;
    public Integer configuredExecutionSlots, deadYesVoteLimit;
    public Long gameEndTicks, nominationDelayTicks, executionPositioningTicks, executionIntervalTicks;
    public Long triggeredPromptTimeoutTicks, eventSplashTicks, votingPopupTicks;
    public Integer maxNominationsByPlayer, maxNominationsOfPlayer, maxEarlyEndCallsByPlayer;
    public Long earlyEndVoteTicks;
    public Double defenderVoiceGain;
    public LocatorBarMode locatorBarMode;
    public net.methanium.veiled.game.items.economy.EconomyConfig economy;
    public MatchEndTimingOverrides matchEnd;
    public MatchEndAudioOverrides matchEndAudio;
    public final java.util.Map<String, String> roleRules = new java.util.LinkedHashMap<>();
    public void setRoleRule(String id, Object value) {
        if (value == null) roleRules.remove(id); else roleRules.put(id, value.toString());
    }

    public static GameConfigOverridesBuilder from(GameConfigOverrides source) {
        if (source == null) source = GameConfigOverrides.none();
        var b = new GameConfigOverridesBuilder();
        b.morningTicks = source.morningTicks(); b.freeDayTicks = source.freeDayTicks();
        b.meetingPositioningTicks = source.meetingPositioningTicks(); b.meetingTicks = source.meetingTicks();
        b.postNominationMinimumTicks = source.postNominationMinimumTicks();
        b.nominationReturnToSeatsTicks = source.nominationReturnToSeatsTicks();
        b.voterTurnMinTicks = source.voterTurnMinTicks(); b.voterTurnMaxTicks = source.voterTurnMaxTicks();
        b.voterTurnStepTicks = source.voterTurnStepTicks(); b.returnHomeTicks = source.returnHomeTicks();
        b.nightMinimumTicks = source.nightMinimumTicks(); b.positionCorrectionGraceTicks = source.positionCorrectionGraceTicks();
        b.configuredExecutionSlots = source.configuredExecutionSlots(); b.deadYesVoteLimit = source.deadYesVoteLimit();
        b.gameEndTicks = source.gameEndTicks(); b.nominationDelayTicks = source.nominationDelayTicks();
        b.executionPositioningTicks = source.executionPositioningTicks(); b.executionIntervalTicks = source.executionIntervalTicks();
        b.triggeredPromptTimeoutTicks = source.triggeredPromptTimeoutTicks(); b.eventSplashTicks = source.eventSplashTicks();
        b.votingPopupTicks = source.votingPopupTicks();
        b.maxNominationsByPlayer = source.maxNominationsByPlayer();
        b.maxNominationsOfPlayer = source.maxNominationsOfPlayer();
        b.maxEarlyEndCallsByPlayer = source.maxEarlyEndCallsByPlayer();
        b.earlyEndVoteTicks = source.earlyEndVoteTicks();
        b.defenderVoiceGain = source.defenderVoiceGain();
        b.locatorBarMode = source.locatorBarMode();
        b.economy = source.economy();
        b.matchEnd = source.matchEnd();
        b.matchEndAudio = source.matchEndAudio();
        b.roleRules.putAll(source.roleRules().values());
        return b;
    }

    public GameConfigOverrides build() {
        return new GameConfigOverrides(morningTicks, freeDayTicks, meetingPositioningTicks, meetingTicks,
            postNominationMinimumTicks, nominationReturnToSeatsTicks, voterTurnMinTicks, voterTurnMaxTicks, voterTurnStepTicks, returnHomeTicks,
            nightMinimumTicks, positionCorrectionGraceTicks, configuredExecutionSlots,
            deadYesVoteLimit, gameEndTicks, nominationDelayTicks, executionPositioningTicks, executionIntervalTicks,
            triggeredPromptTimeoutTicks, eventSplashTicks, votingPopupTicks,
            maxNominationsByPlayer, maxNominationsOfPlayer, maxEarlyEndCallsByPlayer, earlyEndVoteTicks,
            defenderVoiceGain, locatorBarMode, new net.methanium.veiled.config.role.RoleRuleOverrides(roleRules), economy, matchEnd, matchEndAudio);
    }
}
