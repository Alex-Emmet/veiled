package net.methanium.veiled.config;

import static org.junit.jupiter.api.Assertions.assertDoesNotThrow;
import static org.junit.jupiter.api.Assertions.assertThrows;

import org.junit.jupiter.api.Test;

class ConfigValidatorTest {
    @Test
    void validVoterTurnBoundsPass() {
        assertDoesNotThrow(() -> GameConfigValidator.validate(config(100, 200)));
        assertDoesNotThrow(() -> GameConfigValidator.validate(config(125, 175)));
    }

    @Test
    void reversedVoterTurnBoundsFail() {
        assertThrows(IllegalArgumentException.class, () -> GameConfigValidator.validate(config(200, 100)));
    }

    @Test
    void nonMultipleOfFiveVoterTurnBoundsFail() {
        assertThrows(IllegalArgumentException.class, () -> GameConfigValidator.validate(config(101, 200)));
    }

    @Test
    void voterTurnUpperBoundFail() {
        assertThrows(IllegalArgumentException.class, () -> GameConfigValidator.validate(config(100, 201)));
    }

    private static GameConfig config(long min, long max) {
        return new GameConfig(
            40, 1200,
            200, 1200, 200,
             min, max,
             40,
            200, 40, 1, 0.15,
            1, 2,
            40,
            20, 40, 100, 100, 60
        );
    }
}
