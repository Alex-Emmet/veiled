package net.methanium.veiled.config.model;

import net.methanium.veiled.config.settings.GameSettingCatalog;
import net.methanium.veiled.config.settings.GameSettingSection;

import net.methanium.veiled.config.role.RoleRuleOverrides;

public record GameConfigOverrides(
    Long morningTicks, Long freeDayTicks, Long meetingPositioningTicks, Long meetingTicks,
    Long postNominationMinimumTicks, Long nominationReturnToSeatsTicks, Long voterTurnMinTicks, Long voterTurnMaxTicks, Long voterTurnStepTicks,
    Long returnHomeTicks, Long nightMinimumTicks, Long positionCorrectionGraceTicks,
    Integer configuredExecutionSlots, Integer deadYesVoteLimit,
    Long gameEndTicks, Long nominationDelayTicks, Long executionPositioningTicks,
    Long executionIntervalTicks, Long triggeredPromptTimeoutTicks, Long eventSplashTicks,
    Long votingPopupTicks,
    Integer maxNominationsByPlayer, Integer maxNominationsOfPlayer, Integer maxEarlyEndCallsByPlayer,
    Long earlyEndVoteTicks,
    Double defenderVoiceGain,
    LocatorBarMode locatorBarMode,
    RoleRuleOverrides roleRules,
    net.methanium.veiled.game.items.economy.EconomyConfig economy,
    MatchEndTimingOverrides matchEnd,
    MatchEndAudioOverrides matchEndAudio
) {
    public GameConfigOverrides {
        if (roleRules == null) roleRules = RoleRuleOverrides.empty();
    }

    public static GameConfigOverrides none() {
        return new GameConfigOverridesBuilder().build();
    }

    public static GameConfigOverrides all(GameConfig config) {
        var builder = new GameConfigOverridesBuilder();
        builder.morningTicks = config.morningTicks(); builder.freeDayTicks = config.freeDayTicks();
        builder.meetingPositioningTicks = config.meetingPositioningTicks(); builder.meetingTicks = config.meetingTicks();
        builder.postNominationMinimumTicks = config.postNominationMinimumTicks();
        builder.nominationReturnToSeatsTicks = config.nominationReturnToSeatsTicks();
        builder.voterTurnMinTicks = config.voterTurnMinTicks(); builder.voterTurnMaxTicks = config.voterTurnMaxTicks();
        builder.voterTurnStepTicks = config.voterTurnStepTicks(); builder.returnHomeTicks = config.returnHomeTicks();
        builder.nightMinimumTicks = config.nightMinimumTicks(); builder.positionCorrectionGraceTicks = config.positionCorrectionGraceTicks();
        builder.configuredExecutionSlots = config.configuredExecutionSlots(); builder.deadYesVoteLimit = config.deadYesVoteLimit();
        builder.gameEndTicks = config.gameEndTicks(); builder.nominationDelayTicks = config.nominationDelayTicks();
        builder.executionPositioningTicks = config.executionPositioningTicks(); builder.executionIntervalTicks = config.executionIntervalTicks();
        builder.triggeredPromptTimeoutTicks = config.triggeredPromptTimeoutTicks(); builder.eventSplashTicks = config.eventSplashTicks();
        builder.votingPopupTicks = config.votingPopupTicks();
        builder.maxNominationsByPlayer = config.maxNominationsByPlayer(); builder.maxNominationsOfPlayer = config.maxNominationsOfPlayer();
        builder.maxEarlyEndCallsByPlayer = config.maxEarlyEndCallsByPlayer(); builder.earlyEndVoteTicks = config.earlyEndVoteTicks();
        builder.defenderVoiceGain = config.defenderVoiceGain();
        builder.locatorBarMode = config.locatorBarMode();
        builder.economy = config.economy();
        builder.matchEnd = MatchEndTimingOverrides.all(config.matchEnd());
        builder.matchEndAudio = MatchEndAudioOverrides.all(config.matchEndAudio());
        for (var key : net.methanium.veiled.config.settings.GameSettingCatalog.all()) {
            if (key.section() == GameSettingSection.ROLE) builder.setRoleRule(key.id(), key.configuredValue(config));
        }
        return builder.build();
    }
}
