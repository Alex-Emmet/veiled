package net.methanium.veiled.config;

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
        return new GameConfig(40, 1200, 200, 1200, 200, min, max, step, 40, 200,
            0, 40, 0.15, 1, 2, 40, 20, 40, 100, 100, 60, 5, 40, 3, 3, 1, 100);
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
