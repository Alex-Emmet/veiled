package net.methanium.veiled.config;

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
        GameConfigOverrides overrides = new GameConfigOverrides(0L, 9000L, null, null, null, null, null, null, null,
            null, null, null, null, null, null, null, null, null, null, null, null, null, null);
        GameConfig actual = GameConfigResolver.resolve(defaults, overrides);
        assertEquals(0L, actual.morningTicks());
        assertEquals(9000L, actual.freeDayTicks());
        assertEquals(defaults.meetingTicks(), actual.meetingTicks());
    }

    @Test
    void validatesCrossFieldConstraintsAfterMerge() {
        GameConfig defaults = GameConfigEditor.set(GameConfigs.standard(), GameSettingKey.VOTER_TURN_MAX_TICKS, "150");
        GameConfigOverrides overrides = new GameConfigOverrides(null, null, null, null, null, 175L,
            null, null, null, null, null, null, null, null, null, null, null, null, null, null, null, null, null);
        GameConfig effective = GameConfigResolver.resolve(defaults, overrides);
        assertThrows(IllegalArgumentException.class, () -> GameConfigValidator.validate(effective));
    }
}
