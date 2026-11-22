package net.methanium.veiled.server.lobby;

import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CompletionException;
import java.util.function.LongSupplier;
import net.methanium.veiled.Veiled;
import net.methanium.veiled.infrastructure.world.worker.WorldIoExecutor;
import net.methanium.veiled.server.lobby.PublicLobbyCoordinator.Diagnostic;
import net.methanium.veiled.server.lobby.PublicLobbyCoordinator.FailureReason;
import net.methanium.veiled.server.lobby.PublicLobbyCoordinator.FinalizationStatus;
import net.methanium.veiled.server.lobby.bootstrap.PrimaryLobbyInstaller;
import net.methanium.veiled.server.lobby.bootstrap.StableLobbyWriteIntent;

final class LobbyFinalizationController {
    private record PendingWrite(StableLobbyWriteIntent intent,
            WorldIoExecutor.Submission<PrimaryLobbyInstaller.StablePromotion> work) {
        boolean returned() {
            return work.completion().isDone() && work.workerFinished().isDone();
        }
    }

    private final StableInstallationPort port;
    private final LongSupplier clock;
    private final Runnable requireServerThread;
    private PendingWrite pending;
    private StableLobbyWriteIntent intent;
    private boolean admittedForIntent;
    private boolean stopping;
    private String stableRelease;
    private boolean cleanupPending;
    private FinalizationStatus status;
    private long retryAt;
    private int failures;
    private String failure;
    private Diagnostic diagnostic;

    LobbyFinalizationController(StableInstallationPort port, LongSupplier clock, Runnable requireServerThread,
            String stableRelease) {
        this.port = port;
        this.clock = clock;
        this.requireServerThread = requireServerThread;
        this.stableRelease = stableRelease;
        status = port == null ? FinalizationStatus.NOT_REQUIRED : FinalizationStatus.PENDING;
    }

    FinalizationStatus status() { return status; }
    String stableRelease() { return stableRelease; }
    boolean cleanupPending() { return cleanupPending; }
    String failure() { return failure; }
    Diagnostic diagnostic() { return diagnostic; }

    void accept(LobbyHealthCheckpoint checkpoint, long generation) {
        requireServerThread.run();
        if (stopping || intent != null || status != FinalizationStatus.PENDING) return;

        intent = port.accept(checkpoint, generation);
        admittedForIntent = false;
    }

    void sceneRetired() {
        requireServerThread.run();
        if (intent == null || admittedForIntent || status == FinalizationStatus.ATTENTION_REQUIRED) return;

        intent = null;
        pending = null;
        status = FinalizationStatus.PENDING;
        failure = null;
        diagnostic = null;
    }

    void beginShutdown() {
        requireServerThread.run();
        stopping = true;
    }

    boolean canReconcile() {
        return !stopping && intent != null && pending == null && status == FinalizationStatus.RETRY_WAIT;
    }

    boolean requestReconciliation(UUID expectedInstallationId) {
        requireServerThread.run();
        if (!canReconcile() || !intent.installationId().equals(expectedInstallationId)) return false;

        long now = clock.getAsLong();
        retryAt = now;
        dispatchDue(now);
        return true;
    }

    void dispatchDue(long now) {
        requireServerThread.run();
        if (stopping || intent == null || pending != null) return;
        if (status != FinalizationStatus.PENDING
                && (status != FinalizationStatus.RETRY_WAIT || now - retryAt < 0)) return;

        if (!intent.installationId().equals(port.installationId())) {
            recordFailure(false, new IllegalStateException("Stable write belongs to another installation"), true);
            return;
        }

        var work = port.submit(intent);
        admittedForIntent |= work.admitted();
        pending = new PendingWrite(intent, work);
        status = FinalizationStatus.RUNNING;
    }

    boolean writerReturned() {
        return pending == null || pending.returned();
    }

    CompletableFuture<Void> pendingInstallationWrite() {
        var current = pending;
        return current == null ? CompletableFuture.completedFuture(null) : current.work().workerFinished();
    }

    void settleReturnedWrite() {
        requireServerThread.run();
        var current = pending;
        if (current == null || !current.returned()) return;

        try {
            current.work().workerFinished().join();
            if (!current.intent().installationId().equals(port.installationId())) {
                recordFailure(current.work().admitted(), new IllegalStateException("Stable write belongs to another installation"), true);
                return;
            }
            var promotion = current.work().completion().join();
            if (!current.intent().installationId().equals(promotion.receipt().installationId())) {
                recordFailure(current.work().admitted(), new IllegalStateException("Stable receipt belongs to another installation"), true);
                return;
            }

            stableRelease = promotion.receipt().identity().releaseId();
            cleanupPending = promotion.cleanupFailure() != null;
            if (cleanupPending) {
                recordFailure(current.work().admitted(), promotion.cleanupFailure(), false);
                return;
            }

            status = FinalizationStatus.COMPLETE;
            intent = null;
            admittedForIntent = false;
            failure = null;
            diagnostic = null;
        } catch (RuntimeException error) {
            Throwable cause = error instanceof CompletionException && error.getCause() != null ? error.getCause() : error;
            recordFailure(current.work().admitted(), cause, cause instanceof PrimaryLobbyInstaller.IdentityException);
        } finally {
            pending = null;
        }
    }

    private void recordFailure(boolean admitted, Throwable cause, boolean identityMismatch) {
        String message = (admitted ? "Finalization incomplete: " : "Finalization not admitted: ") + cause;
        if (!message.equals(failure)) {
            diagnostic = new Diagnostic(FailureReason.FINALIZATION, UUID.randomUUID());
            Veiled.LOGGER.warn("Primary lobby stability finalization failed, incident {}", diagnostic.incidentId(), cause);
        }
        failure = message;
        if (identityMismatch) {
            status = FinalizationStatus.ATTENTION_REQUIRED;
        } else {
            failures = Math.min(7, failures + 1);
            retryAt = clock.getAsLong() + LobbyRuntimeRetry.delay(failures);
            status = FinalizationStatus.RETRY_WAIT;
        }
    }
}
