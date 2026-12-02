package net.methanium.veiled.server.lobby.bootstrap;

import java.time.Duration;
import java.util.concurrent.CancellationException;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.LinkedBlockingQueue;
import java.util.concurrent.ThreadPoolExecutor;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import java.util.concurrent.atomic.AtomicReference;
import net.methanium.veiled.infrastructure.world.SpatialArtifactPins;
import net.methanium.veiled.infrastructure.world.storage.IoCancellation;
import net.methanium.veiled.infrastructure.world.worker.WorldIoExecutor;

final class PrimaryLobbyAttempt {
    enum State { PREPARING, CANCELLING, RECOVERING, SETTLED, RECOVERY_REQUIRED, INSTALLED }

    @FunctionalInterface
    interface Operation<T> {
        T run(IoCancellation cancellation) throws Exception;
    }

    final WorldIoExecutor worker = new WorldIoExecutor(new ThreadPoolExecutor(1, 1, 0, TimeUnit.MILLISECONDS,
        new LinkedBlockingQueue<>(), Thread.ofPlatform().name("veiled-primary-lobby").factory()));
    final SpatialArtifactPins pins = new SpatialArtifactPins();
    final AtomicReference<State> state = new AtomicReference<>(State.PREPARING);
    private final IoCancellation cancellation = new IoCancellation();
    private final java.util.Optional<Duration> totalContentDeadline;
    private final Duration settlementTimeout;
    volatile PrimaryLobbyInstaller installer;
    volatile String phase = "construction";
    volatile String checkpoint = "none";
    private WorldIoExecutor.CancellableSubmission<?> active;

    PrimaryLobbyAttempt(Duration settlementTimeout) {
        this(java.util.Optional.empty(), settlementTimeout);
    }

    PrimaryLobbyAttempt(Duration phaseTimeout, Duration settlementTimeout) {
        this(java.util.Optional.of(phaseTimeout), settlementTimeout);
    }

    private PrimaryLobbyAttempt(java.util.Optional<Duration> totalContentDeadline, Duration settlementTimeout) {
        this.totalContentDeadline = totalContentDeadline;
        this.settlementTimeout = settlementTimeout;
    }

    <T> T await(String name, Operation<T> operation) throws ExecutionException, InterruptedException, TimeoutException {
        phase = name;
        var submission = worker.submitCancellable(() -> {
            cancellation.check();
            T result = operation.run(cancellation);
            cancellation.check();
            return result;
        }, cancellation::request);
        active = submission;
        return totalContentDeadline.isPresent()
            ? submission.completion().get(totalContentDeadline.orElseThrow().toNanos(), TimeUnit.NANOSECONDS)
            : submission.completion().get();
    }

    CompletableFuture<Void> settleFailure() {
        state.set(State.CANCELLING);
        cancellation.request();
        if (active != null) active.cancel();
        return afterWriter(true);
    }

    CompletableFuture<Void> finishWithoutInstallation() {
        return afterWriter(false);
    }

    private CompletableFuture<Void> afterWriter(boolean recover) {
        var finished = active == null ? CompletableFuture.<Void>completedFuture(null) : active.workerFinished();
        return finished.thenCompose(ignored -> {
            var cleanup = worker.<Void>submit(() -> {
                if (installer != null) {
                    if (recover) {
                        state.set(State.RECOVERING);
                        installer.recover(new IoCancellation());
                    }
                    installer.close();
                }
                return null;
            });
            return cleanup.workerFinished().thenCompose(returned -> cleanup.completion());
        }).whenComplete((ignored, failure) -> {
            state.set(failure == null ? State.SETTLED : State.RECOVERY_REQUIRED);
            worker.drain();
        });
    }

    void waitForSettlement(CompletableFuture<Void> settlement, Throwable originalFailure) {
        boolean interrupted = originalFailure instanceof InterruptedException;
        try {
            settlement.get(settlementTimeout.toNanos(), TimeUnit.NANOSECONDS);
        } catch (InterruptedException failure) {
            interrupted = true;
            requireRecovery();
        } catch (TimeoutException failure) {
            requireRecovery();
        } catch (ExecutionException | CancellationException failure) {
            var cause = failure.getCause() == null ? failure : failure.getCause();
            if (cause != originalFailure) originalFailure.addSuppressed(cause);
        } finally {
            if (interrupted) Thread.currentThread().interrupt();
        }
    }

    private void requireRecovery() {
        state.updateAndGet(current -> current == State.SETTLED ? current : State.RECOVERY_REQUIRED);
    }

    String diagnostics() {
        return phase + ", journal checkpoint " + checkpoint + ", settlement " + state.get();
    }
}
