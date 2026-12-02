package net.methanium.veiled.config;

import net.methanium.veiled.config.model.GameConfig;
import net.methanium.veiled.config.model.GameConfigEditor;
import net.methanium.veiled.config.model.GameConfigs;
import net.methanium.veiled.config.settings.GameSettingKey;

import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import org.junit.jupiter.api.Test;

class GameSettingKeyTest {
    @Test void everyKeyHasMatchingAccessorsAndCanFormatItsResolvedValue() {
        GameConfig config = GameConfigs.standard();
        for (GameSettingKey key : GameSettingKey.values()) {
            assertNotNull(key.value(config), key.id());
            assertNotNull(key.type(), key.id());
            assertTrue(!key.format(key.value(config)).isBlank(), key.id());
        }
    }

    @Test void namedMutationChangesTheRequestedSetting() {
        for (GameSettingKey key : GameSettingKey.values()) {
            Object oldValue = key.value(GameConfigs.standard());
            String raw = switch (key.type()) {
                case TICKS -> switch (key) {
                    case VOTER_TURN_MIN_TICKS -> "45";
                    case VOTER_TURN_MAX_TICKS -> "85";
                    case VOTER_TURN_STEP_TICKS -> "10";
                    default -> ((Long) key.value(GameConfigs.standard())) == 40L ? "60" : "40";
                };
                case INTEGER -> switch (key) {
                    case CONFIGURED_EXECUTION_SLOTS -> "3";
                    case END_OUTER_COST -> "60";
                    default -> "4";
                };
                case DECIMAL -> key == GameSettingKey.DEFENDER_VOICE_GAIN ? "1.42" : "0.42";
                case BOOLEAN -> Boolean.TRUE.equals(oldValue) ? "false" : "true";
                case CHOICE -> "HEADS";
            };
            GameConfig updated = GameConfigEditor.set(GameConfigs.standard(), key, raw);
            assertNotNull(key.value(updated), key.id());
            assertTrue(!key.value(updated).equals(oldValue), key.id());
        }
    }
}
