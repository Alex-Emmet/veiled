package net.methanium.veiled.network;

import static org.junit.jupiter.api.Assertions.*;

import java.util.List;

import org.junit.jupiter.api.Test;

import net.methanium.veiled.config.ConfigValidationException;
import net.methanium.veiled.config.ConfigValidationIssue;
import net.methanium.veiled.server.GameRuleException;
import net.methanium.veiled.server.VeiledOperationException;

class ActionFailureProjectorTest {
    @Test void projectsGameRuleFailure() {
        var result = ActionFailureProjector.project(new GameRuleException("NOMINATOR_CANNOT_NOMINATE"));
        assertEquals("error.veiled.nominator_cannot_nominate", result.messageKey());
        assertTrue(result.clientSafe());
    }

    @Test void projectsTranslatedOperationFailure() {
        var result = ActionFailureProjector.project(VeiledOperationException.translated("error.veiled.map.save_in_progress"));
        assertEquals("error.veiled.map.save_in_progress", result.messageKey());
        assertTrue(result.clientSafe());
    }

    @Test void hidesLiteralOperationFailure() {
        var result = ActionFailureProjector.project(new VeiledOperationException("filesystem path / internal state"));
        assertEquals("error.veiled.action_rejected", result.messageKey());
        assertFalse(result.clientSafe());
    }

    @Test void projectsConfigValidationFailure() {
        var result = ActionFailureProjector.project(new ConfigValidationException(
            List.of(new ConfigValidationIssue("voter_min_above_max"))));
        assertEquals("validation.veiled.game_config.voter_min_above_max", result.messageKey());
    }
}
