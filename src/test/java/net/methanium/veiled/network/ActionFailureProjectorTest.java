package net.methanium.veiled.network;

import net.methanium.veiled.server.runtime.*;

import net.methanium.veiled.network.codec.cartography.*;
import net.methanium.veiled.network.codec.common.*;
import net.methanium.veiled.network.codec.gameplay.*;
import net.methanium.veiled.network.codec.reference.*;
import net.methanium.veiled.network.codec.setup.*;
import net.methanium.veiled.network.payload.gameplay.action.*;
import net.methanium.veiled.network.payload.gameplay.feedback.*;
import net.methanium.veiled.network.payload.gameplay.meeting.*;
import net.methanium.veiled.network.payload.gameplay.shop.*;
import net.methanium.veiled.network.payload.gameplay.spatial.*;
import net.methanium.veiled.network.payload.setup.map.*;
import net.methanium.veiled.network.payload.setup.room.*;
import net.methanium.veiled.network.payload.setup.roster.*;
import net.methanium.veiled.network.payload.setup.settings.*;
import net.methanium.veiled.network.payload.setup.snapshot.*;
import net.methanium.veiled.network.projection.gameplay.*;
import net.methanium.veiled.network.projection.reference.*;
import net.methanium.veiled.network.receiver.documents.*;
import net.methanium.veiled.network.receiver.gameplay.*;
import net.methanium.veiled.network.receiver.inventory.*;
import net.methanium.veiled.network.receiver.mapeditor.*;
import net.methanium.veiled.network.receiver.photography.*;
import net.methanium.veiled.network.receiver.setup.*;
import net.methanium.veiled.network.receiver.spatial.*;


import static org.junit.jupiter.api.Assertions.*;

import java.util.List;
import java.util.concurrent.CompletionException;

import org.junit.jupiter.api.Test;

import net.methanium.veiled.config.validation.ConfigValidationException;
import net.methanium.veiled.config.validation.ConfigValidationIssue;
import net.methanium.veiled.game.session.error.GameRuleException;
import net.methanium.veiled.server.runtime.VeiledOperationException;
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
        assertEquals("error.veiled.operation_failed", result.messageKey());
        assertFalse(result.clientSafe());
    }

    @Test void projectsConfigValidationFailure() {
        var result = ActionFailureProjector.project(new ConfigValidationException(
            List.of(new ConfigValidationIssue("voter_min_above_max"), new ConfigValidationIssue("hunter_threshold_negative"))));
        assertEquals("error.veiled.config.invalid", result.messageKey());
        assertEquals(2, result.details().size());
        assertEquals("validation.veiled.game_config.voter_min_above_max", result.details().getFirst().translationKey());
    }

    @Test void unwrapsCompletionException() {
        var result = ActionFailureProjector.project(new CompletionException(
            VeiledOperationException.translated("error.veiled.map.stale_while_inspecting")));
        assertEquals("error.veiled.map.stale_while_inspecting", result.messageKey());
        assertTrue(result.clientSafe());
    }

    @Test void unwrapsNestedAsyncWrappers() {
        var result = ActionFailureProjector.project(new CompletionException(
            new java.util.concurrent.ExecutionException(new GameRuleException("MAP_EDITOR_STALE_ACTION"))));
        assertEquals("error.veiled.map_editor_stale_action", result.messageKey());
    }

    @Test void structuredCompilationAndOperationPreserveEveryIssue() {
        var issue = new net.methanium.veiled.map.validation.ValidationIssue(
            net.methanium.veiled.map.validation.IssueSeverity.ERROR, "map.acoustic.ambiguous_entrance", "acoustics.portals",
            List.of("120", "65", "-38"), new net.methanium.veiled.map.validation.IssueLocation(120, 65, -38));
        var issues = List.of(issue, issue);
        var compilation = ActionFailureProjector.project(new net.methanium.veiled.map.validation.MapCompilationException(issues));
        var operation = ActionFailureProjector.project(VeiledOperationException.validation("error.veiled.map.publish_blocked", issues));
        assertEquals(2, compilation.details().size());
        assertEquals(compilation.details(), operation.details());
        assertEquals(issue.location(), operation.details().getFirst().location());
        assertTrue(operation.clientSafe());
    }

    @Test void internalArgumentFailureDoesNotLeakOrSearchArbitraryCauses() {
        var result = ActionFailureProjector.project(new IllegalArgumentException("private path",
            VeiledOperationException.translated("error.veiled.map.publish_blocked")));
        assertFalse(result.clientSafe());
        assertTrue(result.arguments().isEmpty());
        assertTrue(result.details().isEmpty());
    }

    @Test void translatedSummarySeparatesGuiAndCommandMessages() {
        var detailed = List.<Component>of(
            Component.translatable("validation.veiled.map.play_area.missing"));
        var failure = VeiledOperationException.translatedSummary("error.veiled.map.publish_blocked", detailed);
        assertEquals(detailed, failure.messages());
        assertEquals("error.veiled.map.publish_blocked", failure.translationKey().orElseThrow());
    }
}
