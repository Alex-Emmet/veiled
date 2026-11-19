package net.methanium.veiled.config.model;

import java.util.Objects;

public final class GameConfigResolver {
    private GameConfigResolver() {}

    public static GameConfig resolve(GameConfig defaults, GameConfigOverrides overrides) {
        Objects.requireNonNull(defaults, "defaults");
        if (overrides == null) overrides = GameConfigOverrides.none();
        return new GameConfig(
            value(overrides.morningTicks(), defaults.morningTicks()),
            value(overrides.freeDayTicks(), defaults.freeDayTicks()),
            value(overrides.meetingPositioningTicks(), defaults.meetingPositioningTicks()),
            value(overrides.meetingTicks(), defaults.meetingTicks()),
            value(overrides.postNominationMinimumTicks(), defaults.postNominationMinimumTicks()),
            value(overrides.nominationReturnToSeatsTicks(), defaults.nominationReturnToSeatsTicks()),
            value(overrides.voterTurnMinTicks(), defaults.voterTurnMinTicks()),
            value(overrides.voterTurnMaxTicks(), defaults.voterTurnMaxTicks()),
            value(overrides.voterTurnStepTicks(), defaults.voterTurnStepTicks()),
            value(overrides.returnHomeTicks(), defaults.returnHomeTicks()),
            value(overrides.nightMinimumTicks(), defaults.nightMinimumTicks()),
            value(overrides.positionCorrectionGraceTicks(), defaults.positionCorrectionGraceTicks()),
            value(overrides.configuredExecutionSlots(), defaults.configuredExecutionSlots()),
            value(overrides.deadYesVoteLimit(), defaults.deadYesVoteLimit()),
            value(overrides.gameEndTicks(), defaults.gameEndTicks()),
            value(overrides.nominationDelayTicks(), defaults.nominationDelayTicks()),
            value(overrides.executionPositioningTicks(), defaults.executionPositioningTicks()),
            value(overrides.executionIntervalTicks(), defaults.executionIntervalTicks()),
            value(overrides.triggeredPromptTimeoutTicks(), defaults.triggeredPromptTimeoutTicks()),
            value(overrides.eventSplashTicks(), defaults.eventSplashTicks()),
            value(overrides.votingPopupTicks(), defaults.votingPopupTicks()),
            value(overrides.maxNominationsByPlayer(), defaults.maxNominationsByPlayer()),
            value(overrides.maxNominationsOfPlayer(), defaults.maxNominationsOfPlayer()),
            value(overrides.maxEarlyEndCallsByPlayer(), defaults.maxEarlyEndCallsByPlayer()),
            value(overrides.earlyEndVoteTicks(), defaults.earlyEndVoteTicks()),
            value(overrides.defenderVoiceGain(), defaults.defenderVoiceGain()),
            overrides.locatorBarMode() == null ? defaults.locatorBarMode() : overrides.locatorBarMode(),
            resolveRoleRules(defaults.roleRules(), overrides.roleRules()),
            overrides.economy() == null ? defaults.economy() : overrides.economy(),
            overrides.matchEnd() == null ? defaults.matchEnd() : overrides.matchEnd().resolve(defaults.matchEnd()),
            overrides.matchEndAudio() == null ? defaults.matchEndAudio() : overrides.matchEndAudio().resolve(defaults.matchEndAudio()));
    }

    private static net.methanium.veiled.config.role.RoleRuleConfig resolveRoleRules(
            net.methanium.veiled.config.role.RoleRuleConfig defaults,
            net.methanium.veiled.config.role.RoleRuleOverrides overrides) {
        var resolved = new java.util.LinkedHashMap<>(defaults.values());
        if (overrides != null) resolved.putAll(overrides.values());
        return new net.methanium.veiled.config.role.RoleRuleConfig(resolved);
    }

    private static long value(Long override, long fallback) { return override == null ? fallback : override; }
    private static int value(Integer override, int fallback) { return override == null ? fallback : override; }
    private static double value(Double override, double fallback) { return override == null ? fallback : override; }
    private static boolean value(Boolean override, boolean fallback) { return override == null ? fallback : override; }
}
