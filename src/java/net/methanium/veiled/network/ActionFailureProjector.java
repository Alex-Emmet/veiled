package net.methanium.veiled.network;

import java.util.List;
import java.util.Locale;
import java.util.concurrent.CompletionException;
import java.util.concurrent.ExecutionException;

import net.methanium.veiled.config.ConfigValidationException;
import net.methanium.veiled.server.GameRuleException;
import net.methanium.veiled.server.VeiledOperationException;

public final class ActionFailureProjector {
    private ActionFailureProjector() {}

    public record View(String messageKey, List<String> arguments, boolean clientSafe) {
        public View { arguments = List.copyOf(arguments); }
        public static View generic() {
            return new View("error.veiled.action_rejected", List.of(), false);
        }
    }

    public static View project(Throwable failure) {
        Throwable cause = unwrap(failure);
        if (cause instanceof GameRuleException rule) {
            return new View("error.veiled." + rule.code().toLowerCase(Locale.ROOT), rule.arguments(), true);
        }
        if (cause instanceof ConfigValidationException validation && !validation.issues().isEmpty()) {
            var issue = validation.issues().getFirst();
            return new View(issue.translationKey(), issue.arguments(), true);
        }
        if (cause instanceof VeiledOperationException operation) {
            return operation.translationKey().map(key -> new View(key, operation.translationArguments(), true))
                .orElseGet(View::generic);
        }
        return View.generic();
    }

    static Throwable unwrap(Throwable failure) {
        Throwable current = failure;
        while ((current instanceof CompletionException || current instanceof ExecutionException)
                && current.getCause() != null) {
            current = current.getCause();
        }
        return current;
    }
}
