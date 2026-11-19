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


import java.util.List;
import java.util.Locale;

import net.methanium.veiled.config.validation.ConfigValidationException;
import net.methanium.veiled.game.session.error.GameRuleException;
import net.methanium.veiled.server.runtime.VeiledOperationException;
import net.methanium.veiled.server.diagnostic.DiagnosticIssue;
import net.methanium.veiled.server.diagnostic.FailureCauses;
import net.methanium.veiled.map.validation.MapCompilationException;

public final class ActionFailureProjector {
    private ActionFailureProjector() {}

    public record View(String messageKey, List<String> arguments, List<DiagnosticIssue> details, boolean clientSafe) {
        public View { arguments = List.copyOf(arguments); details = List.copyOf(details); }
        public static View generic() {
            return new View("error.veiled.operation_failed", List.of(), List.of(), false);
        }
    }

    public static View project(Throwable failure) {
        Throwable cause = unwrap(failure);
        if (cause instanceof net.methanium.veiled.game.content.role.roster.search.RosterSearchBudgetExceededException)
            return new View("error.veiled.roster_search_budget_exceeded", List.of(), List.of(), true);
        if (cause instanceof GameRuleException rule) {
            return new View("error.veiled." + rule.code().toLowerCase(Locale.ROOT), rule.arguments(), List.of(), true);
        }
        if (cause instanceof ConfigValidationException validation && !validation.issues().isEmpty()) {
            return new View("error.veiled.config.invalid", List.of(),
                validation.issues().stream().map(DiagnosticIssue::fromConfig).toList(), true);
        }
        if (cause instanceof MapCompilationException compilation) {
            return new View("error.veiled.map.compilation_invalid", List.of(),
                compilation.issues().stream().map(DiagnosticIssue::from).toList(), true);
        }
        if (cause instanceof net.methanium.veiled.map.persistence.MapStorageException storage) {
            String key = switch (storage.kind()) {
                case NOT_FOUND -> "error.veiled.map.unknown_id";
                case MIGRATION_UNAVAILABLE -> "error.veiled.map.migration_unavailable";
                case INVALID_CONTENT -> "error.veiled.map.publish_blocked";
                case STORAGE_FAILURE -> "error.veiled.operation_failed";
                case RECONCILIATION_REQUIRED -> "error.veiled.map.publication_reconciliation_required";
                case COMMITTED_CLEANUP_FAILED -> "error.veiled.map.checkpoint_committed_cleanup_failed";
            };
            return new View(key, switch (storage.kind()) {
                case NOT_FOUND, MIGRATION_UNAVAILABLE -> List.of(storage.mapId());
                default -> List.of();
            }, storage.issues().stream().filter(issue -> issue.severity() == net.methanium.veiled.map.validation.IssueSeverity.ERROR).map(DiagnosticIssue::from).toList(), true);
        }
        if (cause instanceof VeiledOperationException operation) {
            return operation.translationKey().map(key -> new View(key, operation.translationArguments(), operation.details(), true))
                .orElseGet(View::generic);
        }
        return View.generic();
    }

    static Throwable unwrap(Throwable failure) {
        return FailureCauses.unwrap(failure);
    }
}
