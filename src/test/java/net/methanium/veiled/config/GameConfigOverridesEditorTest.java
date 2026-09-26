package net.methanium.veiled.config;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;

import org.junit.jupiter.api.Test;

class GameConfigOverridesEditorTest {
    @Test void everySettingCanBeSetToZeroAndCleared() {
        for (GameSettingKey key : GameSettingKey.values()) {
            String zero = switch (key.type()) {
                case TICKS, INTEGER -> "0";
                case DECIMAL -> "0.0";
            };
            GameConfigOverrides updated = GameConfigOverridesEditor.set(GameConfigOverrides.none(), key, zero);
            Object expected = switch (key.type()) {
                case TICKS -> 0L;
                case INTEGER -> 0;
                case DECIMAL -> 0.0;
            };
            assertEquals(expected, key.overrideValue(updated), key.id());
            assertNull(key.overrideValue(GameConfigOverridesEditor.clear(updated, key)), key.id());
        }
    }
}
