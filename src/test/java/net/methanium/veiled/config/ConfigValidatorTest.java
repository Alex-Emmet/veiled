package net.methanium.veiled.config;

import static org.junit.jupiter.api.Assertions.assertDoesNotThrow;
import static org.junit.jupiter.api.Assertions.assertThrows;

import org.junit.jupiter.api.Test;

class ConfigValidatorTest {
    @Test
    void validVoterTurnBoundsPass() {
        assertDoesNotThrow(() -> ConfigValidator.validate(config(100, 200)));
        assertDoesNotThrow(() -> ConfigValidator.validate(config(125, 175)));
    }

    @Test
    void reversedVoterTurnBoundsFail() {
        assertThrows(IllegalArgumentException.class, () -> ConfigValidator.validate(config(200, 100)));
    }

    @Test
    void nonMultipleOfFiveVoterTurnBoundsFail() {
        assertThrows(IllegalArgumentException.class, () -> ConfigValidator.validate(config(101, 200)));
    }

    @Test
    void voterTurnUpperBoundFail() {
        assertThrows(IllegalArgumentException.class, () -> ConfigValidator.validate(config(100, 201)));
    }

    private static WaitingConfig config(long min, long max) {
        return new WaitingConfig("development", "auto_standard", new GameConfig(
            40, 1200,
            200, 1200, 200,
            min, max,
            40,
            200, 1200,
            100, 40, 0.15,
            1, 2, 2,
            40,
            20, 40, 100, 100, 60, 0.5, 0.5
        ));
    }
}
