package net.methanium.veiled.network;

import static org.junit.jupiter.api.Assertions.*;

import java.util.List;
import java.util.concurrent.CompletionException;

import org.junit.jupiter.api.Test;

import net.methanium.veiled.config.ConfigValidationException;
import net.methanium.veiled.config.ConfigValidationIssue;
import net.methanium.veiled.server.GameRuleException;
import net.methanium.veiled.server.VeiledOperationException;
import net.minecraft.network.chat.Component;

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

    @Test void unwrapsCompletionException() {
        var result = ActionFailureProjector.project(new CompletionException(
            VeiledOperationException.translated("error.veiled.map.stale_while_inspecting")));
        assertEquals("error.veiled.map.stale_while_inspecting", result.messageKey());
        assertTrue(result.clientSafe());
    }

    @Test void unwrapsNestedAsyncWrappers() {
        var result = ActionFailureProjector.project(new CompletionException(
            new CompletionException(new GameRuleException("MAP_EDITOR_STALE_ACTION"))));
        assertEquals("error.veiled.map_editor_stale_action", result.messageKey());
    }

    @Test void translatedSummarySeparatesGuiAndCommandMessages() {
        var detailed = List.<Component>of(
            Component.translatable("validation.veiled.map.play_area.missing"));
        var failure = VeiledOperationException.translatedSummary("error.veiled.map.publish_blocked", detailed);
        assertEquals(detailed, failure.messages());
        assertEquals("error.veiled.map.publish_blocked", failure.translationKey().orElseThrow());
    }
}
