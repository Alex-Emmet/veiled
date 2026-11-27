package net.methanium.veiled.server.lobby;

import net.methanium.veiled.server.lobby.inventory.LobbyArtifactIntegrityException;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertSame;

import java.io.IOException;
import java.nio.file.AccessDeniedException;
import java.util.concurrent.CancellationException;
import java.util.concurrent.CompletionException;
import net.methanium.veiled.infrastructure.acoustic.geometry.InvalidAcousticArtifactException;
import net.methanium.veiled.infrastructure.navigation.storage.InvalidNavigationArtifactException;
import org.junit.jupiter.api.Test;

class LobbyPreparationFailurePolicyTest {
    @Test
    void retriesBusyWorkersButRejectsInvalidArtifacts() {
        var busy = new java.util.concurrent.RejectedExecutionException("Artifact queue is full");
        assertEquals(LobbyFailureDisposition.RETRY, LobbyPreparationFailurePolicy.classify(busy, false).disposition());
        var invalid = new InvalidNavigationArtifactException("Navigation artifact exceeds its format bounds");
        assertEquals(LobbyFailureDisposition.RECOVERY_REQUIRED,
            LobbyPreparationFailurePolicy.classify(invalid, false).disposition());
    }

    @Test
    void unwrapsAsyncExceptionsAndPreservesStorageEvidence() {
        var transientFailure = new IOException("Storage interrupted");
        var wrapped = LobbyPreparationFailurePolicy.classify(new CompletionException(transientFailure), false);
        assertSame(transientFailure, wrapped.cause());
        assertEquals(LobbyFailureDisposition.RETRY, wrapped.disposition());

        var higherLevelFailure = new IllegalStateException("Unexpected failure", transientFailure);
        for (var failure : new Exception[] {higherLevelFailure, new AccessDeniedException("file"),
                new InvalidAcousticArtifactException("bad format"), new LobbyArtifactIntegrityException("digest mismatch")}) {
            var recovery = LobbyPreparationFailurePolicy.classify(failure, false);
            assertSame(failure, recovery.cause());
            assertEquals(LobbyFailureDisposition.RECOVERY_REQUIRED, recovery.disposition());
        }

        var cancelled = new CancellationException();
        assertEquals(LobbyFailureDisposition.CANCELLED, LobbyPreparationFailurePolicy.classify(cancelled, true).disposition());
        assertEquals(LobbyFailureDisposition.RETRY, LobbyPreparationFailurePolicy.classify(cancelled, false).disposition());
    }
}
