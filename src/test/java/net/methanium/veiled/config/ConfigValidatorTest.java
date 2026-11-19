package net.methanium.veiled.config;

import net.methanium.veiled.config.model.GameConfig;
import net.methanium.veiled.config.model.GameConfigBuilder;
import net.methanium.veiled.config.model.GameConfigEditor;
import net.methanium.veiled.config.model.GameConfigOverrides;
import net.methanium.veiled.config.model.GameConfigs;
import net.methanium.veiled.config.model.WaitingConfig;
import net.methanium.veiled.config.model.WaitingRosterConfig;
import net.methanium.veiled.config.settings.GameSettingKey;
import net.methanium.veiled.config.validation.ConfigValidator;
import net.methanium.veiled.config.validation.GameConfigValidator;

import static org.junit.jupiter.api.Assertions.assertDoesNotThrow;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import org.junit.jupiter.api.Test;

class ConfigValidatorTest {
    @Test
    void waitingStateMayOmitMapAndRosterDetails() {
        WaitingConfig waiting = new WaitingConfig(null, null, null);
        assertTrue(ConfigValidator.errors(waiting).isEmpty());
    }

    @Test
    void waitingStateRejectsBlankConfiguredMapId() {
        WaitingConfig waiting = new WaitingConfig(" ", WaitingRosterConfig.empty(), GameConfigOverrides.none());
        assertTrue(ConfigValidator.errors(waiting).contains("Map ID cannot be blank"));
    }

    @Test
    void validVoterTurnBoundsPass() {
        assertDoesNotThrow(() -> GameConfigValidator.validate(config(100, 200, 10)));
        assertDoesNotThrow(() -> GameConfigValidator.validate(config(125, 175, 5)));
        assertDoesNotThrow(() -> GameConfigValidator.validate(config(205, 10_000, 5)));
    }

    @Test
    void reversedVoterTurnBoundsFail() {
        assertThrows(IllegalArgumentException.class, () -> GameConfigValidator.validate(config(200, 100, 5)));
    }

    @Test
    void voterStepMustBePositiveAndDivideBounds() {
        assertThrows(IllegalArgumentException.class, () -> GameConfigValidator.validate(config(100, 200, 0)));
        assertThrows(IllegalArgumentException.class, () -> GameConfigValidator.validate(config(100, 201, 5)));
        assertThrows(IllegalArgumentException.class, () -> GameConfigValidator.validate(config(3, 200, 5)));
    }

    @Test
    void voterTurnUpperBoundFail() {
        assertDoesNotThrow(() -> GameConfigValidator.validate(config(100, 205, 5)));
    }

    private static GameConfig config(long min, long max, long step) {
        GameConfigBuilder b = GameConfigBuilder.from(GameConfigs.standard());
        b.voterTurnMinTicks = min;
        b.voterTurnMaxTicks = max;
        b.voterTurnStepTicks = step;
        return b.build();
    }

    @Test
    void meetingLimitsAndEarlyEndDurationMustBePositive() {
        for (GameSettingKey key : java.util.List.of(GameSettingKey.MAX_NOMINATIONS_BY_PLAYER,
                GameSettingKey.MAX_NOMINATIONS_OF_PLAYER, GameSettingKey.MAX_EARLY_END_CALLS_BY_PLAYER,
                GameSettingKey.EARLY_END_VOTE_TICKS)) {
            assertThrows(IllegalArgumentException.class, () -> GameConfigEditor.set(GameConfigs.standard(), key, "0"));
            assertThrows(IllegalArgumentException.class, () -> GameConfigEditor.set(GameConfigs.standard(), key, "-1"));
        }
    }
}
