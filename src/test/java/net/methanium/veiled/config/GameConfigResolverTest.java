package net.methanium.veiled.config;

import net.methanium.veiled.config.model.GameConfig;
import net.methanium.veiled.config.model.GameConfigBuilder;
import net.methanium.veiled.config.model.GameConfigEditor;
import net.methanium.veiled.config.model.GameConfigOverrides;
import net.methanium.veiled.config.model.GameConfigOverridesBuilder;
import net.methanium.veiled.config.model.GameConfigResolver;
import net.methanium.veiled.config.model.GameConfigs;
import net.methanium.veiled.config.settings.GameSettingCatalog;
import net.methanium.veiled.config.settings.GameSettingKey;
import net.methanium.veiled.config.validation.ConfigValidationException;
import net.methanium.veiled.config.validation.GameConfigValidator;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

import org.junit.jupiter.api.Test;

class GameConfigResolverTest {
    @Test
    void noOverridesUsesMapDefaults() {
        GameConfig defaults = GameConfigs.standard();
        assertEquals(defaults, GameConfigResolver.resolve(defaults, GameConfigOverrides.none()));
    }

    @Test
    void zeroIsAnOverrideAndOtherValuesInherit() {
        GameConfig defaults = GameConfigs.standard();
        var builder = GameConfigOverridesBuilder.from(GameConfigOverrides.none());
        builder.morningTicks = 0L;
        builder.freeDayTicks = 9000L;
        GameConfigOverrides overrides = builder.build();
        GameConfig actual = GameConfigResolver.resolve(defaults, overrides);
        assertEquals(0L, actual.morningTicks());
        assertEquals(9000L, actual.freeDayTicks());
        assertEquals(defaults.meetingTicks(), actual.meetingTicks());
    }

    @Test
    void validatesCrossFieldConstraintsAfterMerge() {
        GameConfig defaults = GameConfigEditor.set(GameConfigs.standard(), GameSettingKey.VOTER_TURN_MAX_TICKS, "150");
        var builder = GameConfigOverridesBuilder.from(GameConfigOverrides.none());
        builder.voterTurnMinTicks = 175L;
        GameConfigOverrides overrides = builder.build();
        GameConfig effective = GameConfigResolver.resolve(defaults, overrides);
        assertThrows(IllegalArgumentException.class, () -> GameConfigValidator.validate(effective));
    }

    @Test
    void meetingSettingsPassThroughBuildersOverridesAndResolver() {
        GameConfig defaults = GameConfigs.standard();
        var builder = GameConfigOverridesBuilder.from(GameConfigOverrides.none());
        GameSettingKey.MAX_NOMINATIONS_BY_PLAYER.setOverride(builder, "4");
        GameSettingKey.MAX_NOMINATIONS_OF_PLAYER.setOverride(builder, "5");
        GameSettingKey.MAX_EARLY_END_CALLS_BY_PLAYER.setOverride(builder, "2");
        GameSettingKey.EARLY_END_VOTE_TICKS.setOverride(builder, "7s");
        GameConfig effective = GameConfigResolver.resolve(defaults, GameConfigOverridesBuilder.from(builder.build()).build());
        assertEquals(4, effective.maxNominationsByPlayer());
        assertEquals(5, effective.maxNominationsOfPlayer());
        assertEquals(2, effective.maxEarlyEndCallsByPlayer());
        assertEquals(140, effective.earlyEndVoteTicks());
        assertEquals(effective, GameConfigBuilder.from(effective).build());
        assertEquals(effective, GameConfigResolver.resolve(defaults, GameConfigOverrides.all(effective)));
        for (GameSettingKey key : java.util.List.of(GameSettingKey.MAX_NOMINATIONS_BY_PLAYER,
                GameSettingKey.MAX_NOMINATIONS_OF_PLAYER, GameSettingKey.MAX_EARLY_END_CALLS_BY_PLAYER,
                GameSettingKey.EARLY_END_VOTE_TICKS)) key.clearOverride(builder);
        assertEquals(defaults, GameConfigResolver.resolve(defaults, builder.build()));
    }

    @Test
    void generalDeadlineOverridePassesThroughSettingBuilders() {
        GameConfig defaults = GameConfigs.standard();
        var overrides = GameSettingCatalog.require("generalDayNumber")
            .setOverride(GameConfigOverrides.none(), "6");
        GameConfig effective = GameConfigResolver.resolve(defaults, overrides);
        assertEquals(6, effective.generalDayNumber());
        assertEquals(effective, GameConfigBuilder.from(effective).build());
        assertEquals(6, GameConfigResolver.resolve(defaults, GameConfigOverrides.all(effective)).generalDayNumber());
    }

    @Test
    void defenderGainPassesThroughSettingsAndRejectsAttenuationOrNonFiniteValues() {
        GameConfig defaults = GameConfigs.standard();
        assertEquals(1.0D, defaults.defenderVoiceGain());
        var overrides = GameConfigOverridesBuilder.from(GameConfigOverrides.none());
        GameSettingKey.DEFENDER_VOICE_GAIN.setOverride(overrides, "2.5");
        GameConfig effective = GameConfigResolver.resolve(defaults, GameConfigOverridesBuilder.from(overrides.build()).build());
        assertEquals(2.5D, effective.defenderVoiceGain());
        assertEquals(effective, GameConfigBuilder.from(effective).build());
        assertEquals(effective, GameConfigResolver.resolve(defaults, GameConfigOverrides.all(effective)));
        GameSettingKey.DEFENDER_VOICE_GAIN.clearOverride(overrides);
        assertEquals(defaults, GameConfigResolver.resolve(defaults, overrides.build()));
        for (String invalid : java.util.List.of("0.5", "NaN", "Infinity")) {
            assertThrows(ConfigValidationException.class,
                () -> GameConfigEditor.set(defaults, GameSettingKey.DEFENDER_VOICE_GAIN, invalid));
        }
    }
}
