package net.methanium.veiled.network;

import java.util.List;
import java.util.Locale;

import net.methanium.veiled.config.ConfigValidationException;
import net.methanium.veiled.server.GameRuleException;
import net.methanium.veiled.server.VeiledOperationException;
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
        if (cause instanceof net.methanium.veiled.game.role.RosterSearchBudgetExceededException)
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
