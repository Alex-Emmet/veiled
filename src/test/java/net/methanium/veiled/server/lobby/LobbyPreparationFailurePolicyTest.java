package net.methanium.veiled.server.lobby;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;

import java.io.IOException;
import java.nio.file.AccessDeniedException;
import java.util.concurrent.CancellationException;
import java.util.concurrent.CompletionException;
import net.methanium.veiled.infrastructure.acoustic.geometry.InvalidAcousticArtifactException;
import net.methanium.veiled.infrastructure.navigation.storage.NavigationAdmission;
import net.methanium.veiled.infrastructure.navigation.storage.NavigationBytes;
import net.methanium.veiled.infrastructure.navigation.storage.NavigationCapacityException;
import org.junit.jupiter.api.Test;

class LobbyPreparationFailurePolicyTest {
    @Test
    void retriesTemporaryCapacityContentionButRejectsOversizedArtifacts() throws Exception {
        var admission = new NavigationAdmission(2, 2, 2, 1);
        try (var occupied = NavigationBytes.allocate(2, admission, null)) {
            var busy = assertThrows(NavigationCapacityException.class, () -> NavigationBytes.allocate(1, admission, null));
            assertEquals(NavigationCapacityException.Reason.BUSY, busy.reason());
            assertEquals(LobbyFailureDisposition.RETRY, LobbyPreparationFailurePolicy.classify(busy, false).disposition());
        }
        try (var available = NavigationBytes.allocate(1, admission, null)) {
            assertNotNull(available);
        }
        var oversized = assertThrows(NavigationCapacityException.class, () -> NavigationBytes.allocate(3, admission, null));
        assertEquals(NavigationCapacityException.Reason.EXCEEDS_LIMIT, oversized.reason());
        assertEquals(LobbyFailureDisposition.RECOVERY_REQUIRED,
            LobbyPreparationFailurePolicy.classify(oversized, false).disposition());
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
