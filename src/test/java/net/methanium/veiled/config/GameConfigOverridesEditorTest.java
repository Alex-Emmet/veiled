package net.methanium.veiled.config;

import net.methanium.veiled.config.model.GameConfigOverrides;
import net.methanium.veiled.config.model.GameConfigOverridesEditor;
import net.methanium.veiled.config.model.GameConfigResolver;
import net.methanium.veiled.config.model.GameConfigs;
import net.methanium.veiled.config.model.LocatorBarMode;
import net.methanium.veiled.config.settings.GameSettingKey;
import net.methanium.veiled.config.settings.GameSettingOverrideChange;
import net.methanium.veiled.config.validation.GameConfigValidator;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;

import org.junit.jupiter.api.Test;
import java.util.List;

class GameConfigOverridesEditorTest {
    @Test void everySettingCanBeSetToZeroAndCleared() {
        for (GameSettingKey key : GameSettingKey.values()) {
            String zero = switch (key.type()) {
                case TICKS, INTEGER -> "0";
                case DECIMAL -> "0.0";
                case BOOLEAN -> "false";
                case CHOICE -> "OFF";
            };
            GameConfigOverrides updated = GameConfigOverridesEditor.set(GameConfigOverrides.none(), key, zero);
            Object expected = switch (key.type()) {
                case TICKS -> 0L;
                case INTEGER -> 0;
                case DECIMAL -> 0.0;
                case BOOLEAN -> false;
                case CHOICE -> LocatorBarMode.OFF;
            };
            assertEquals(expected, key.overrideValue(updated), key.id());
            for (GameSettingKey other : GameSettingKey.values()) {
                if (other != key) assertNull(other.overrideValue(updated), key.id() + " changed " + other.id());
            }
            assertNull(key.overrideValue(GameConfigOverridesEditor.clear(updated, key)), key.id());
        }
    }

    @Test void votingTimingCanBeAppliedAtomically() {
        GameConfigOverrides result = GameConfigOverridesEditor.apply(GameConfigOverrides.none(), List.of(
            new GameSettingOverrideChange.Set(GameSettingKey.VOTER_TURN_MIN_TICKS, "102"),
            new GameSettingOverrideChange.Set(GameSettingKey.VOTER_TURN_MAX_TICKS, "198"),
            new GameSettingOverrideChange.Set(GameSettingKey.VOTER_TURN_STEP_TICKS, "6")));
        assertEquals(102L, result.voterTurnMinTicks());
        assertEquals(198L, result.voterTurnMaxTicks());
        assertEquals(6L, result.voterTurnStepTicks());
        GameConfigValidator.validate(GameConfigResolver.resolve(GameConfigs.standard(), result));
    }
}
