package net.methanium.veiled.server.lobby;

import java.io.IOException;
import java.nio.file.AccessDeniedException;
import java.nio.file.NoSuchFileException;
import java.util.Objects;
import java.util.concurrent.CancellationException;
import java.util.concurrent.CompletionException;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.RejectedExecutionException;
import net.methanium.veiled.infrastructure.acoustic.geometry.InvalidAcousticArtifactException;
import net.methanium.veiled.infrastructure.navigation.storage.InvalidNavigationArtifactException;
import net.methanium.veiled.infrastructure.navigation.storage.NavigationCapacityException;
import net.methanium.veiled.map.validation.MapCompilationException;

public final class LobbyPreparationFailurePolicy {
    public record Decision(LobbyFailureDisposition disposition, Throwable cause) {}

    private LobbyPreparationFailurePolicy() {}

    public static Decision classify(Throwable failure, boolean cancellationExpected) {
        Throwable cause = unwrapAsync(failure);
        if (cause instanceof CancellationException) {
            return new Decision(cancellationExpected ? LobbyFailureDisposition.CANCELLED
                : LobbyFailureDisposition.RETRY, cause);
        }
        if (cause instanceof NavigationCapacityException capacity) {
            return new Decision(capacity.reason() == NavigationCapacityException.Reason.BUSY
                ? LobbyFailureDisposition.RETRY : LobbyFailureDisposition.RECOVERY_REQUIRED, cause);
        }
        if (cause instanceof InvalidNavigationArtifactException
                || cause instanceof InvalidAcousticArtifactException
                || cause instanceof LobbyArtifactIntegrityException
                || cause instanceof MapCompilationException
                || cause instanceof NoSuchFileException
                || cause instanceof AccessDeniedException) {
            return new Decision(LobbyFailureDisposition.RECOVERY_REQUIRED, cause);
        }
        if (cause instanceof IOException || cause instanceof RejectedExecutionException
                || cause instanceof LobbyPreparationTimeoutException) {
            return new Decision(LobbyFailureDisposition.RETRY, cause);
        }
        return new Decision(LobbyFailureDisposition.RECOVERY_REQUIRED, cause);
    }

    public static Throwable unwrapAsync(Throwable failure) {
        Throwable result = Objects.requireNonNull(failure);
        while ((result instanceof CompletionException || result instanceof ExecutionException)
                && result.getCause() != null) {
            result = result.getCause();
        }
        return result;
    }
}
