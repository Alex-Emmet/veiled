package net.methanium.veiled.map.runtime;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.TimeUnit;
import java.util.function.Function;
import java.util.function.LongSupplier;
import java.util.function.Predicate;
import java.util.stream.Stream;
import net.methanium.veiled.Veiled;
import net.methanium.veiled.map.authoring.MapEditorWorkspace;
import net.methanium.veiled.server.diagnostic.FailureCauses;

final class DetachedEditorCheckpoints {
    private static final long INITIAL_RETRY_NANOS = TimeUnit.SECONDS.toNanos(1);
    private static final long MAX_RETRY_NANOS = TimeUnit.SECONDS.toNanos(30);

    static final class Checkpoint {
        final MapEditorWorkspace workspace;
        final MapEditorWorkspace.Actor actor;
        Throwable failure;
        long retryAtNanos;
        long retryDelayNanos = INITIAL_RETRY_NANOS;

        Checkpoint(MapEditorWorkspace workspace) {
            this.workspace = workspace;
            this.actor = java.util.Objects.requireNonNull(workspace.lastActor());
        }
    }

    private final EditorRuntimeRegistry runtimes;
    private final Predicate<RuntimeMap> saving;
    private final Function<Checkpoint, CompletableFuture<Void>> attempt;
    private final LongSupplier clock;
    private final Map<UUID, Checkpoint> retained = new LinkedHashMap<>();
    private boolean closing;

    DetachedEditorCheckpoints(EditorRuntimeRegistry runtimes, Predicate<RuntimeMap> saving,
            Function<Checkpoint, CompletableFuture<Void>> attempt, LongSupplier clock) {
        this.clock = clock;
        this.runtimes = runtimes;
        this.saving = saving;
        this.attempt = attempt;
    }

    void retain(MapEditorWorkspace workspace) {
        if (workspace == null || workspace.runtime() == null) return;
        var runtime = workspace.runtime();
        if (!workspace.requiresCheckpoint(runtimes.worldRevision(runtime), runtimes.contentEvidence(runtime))
                && !saving.test(runtime)) return;
        retained.computeIfAbsent(workspace.id(), ignored -> new Checkpoint(workspace));
        workspace.retainForCheckpoint();
    }

    void release(MapEditorWorkspace workspace) {
        if (workspace != null && retained.remove(workspace.id()) != null) workspace.releaseCheckpointRetention();
    }

    boolean owns(RuntimeMap runtime) {
        return retained.values().stream().anyMatch(checkpoint -> checkpoint.workspace.runtime() == runtime);
    }

    Stream<String> diagnostics() {
        return retained.values().stream().map(checkpoint -> "retained checkpoint="
            + checkpoint.workspace.mapId() + ", initiated by=" + checkpoint.actor.name()
            + ", status=" + (checkpoint.failure == null ? "pending" : checkpoint.failure.getClass().getSimpleName()));
    }

    void retry() {
        for (var checkpoint : retained.values()) clearFailure(checkpoint);
        advance();
    }

    void advance() {
        for (var checkpoint : List.copyOf(retained.values())) {
            var workspace = checkpoint.workspace;
            boolean retryPending = checkpoint.failure != null
                && (!closing || clock.getAsLong() - checkpoint.retryAtNanos < 0);
            if (retryPending || !closing && !workspace.participants().isEmpty()
                    || saving.test(workspace.runtime()) || workspace.state() != MapEditorWorkspace.State.READY) continue;
            try {
                attempt.apply(checkpoint).whenComplete((ignored, failure) -> {
                    if (failure == null) clearFailure(checkpoint);
                    else recordFailure(checkpoint, failure);
                });
            } catch (RuntimeException failure) {
                recordFailure(checkpoint, failure);
            }
            break;
        }
    }

    void beginShutdown() { closing = true; }
    boolean isSettled() { return retained.isEmpty(); }

    private static void clearFailure(Checkpoint checkpoint) {
        checkpoint.failure = null;
        checkpoint.retryDelayNanos = INITIAL_RETRY_NANOS;
    }

    private void recordFailure(Checkpoint checkpoint, Throwable failure) {
        var cause = FailureCauses.unwrap(failure);
        var previous = checkpoint.failure;
        if (previous == null || previous.getClass() != cause.getClass()
                || !java.util.Objects.equals(previous.getMessage(), cause.getMessage())) {
            Veiled.LOGGER.warn("Draft checkpoint retained for map {}", checkpoint.workspace.mapId(), cause);
        }
        checkpoint.failure = cause;
        checkpoint.retryAtNanos = clock.getAsLong() + checkpoint.retryDelayNanos;
        checkpoint.retryDelayNanos = Math.min(MAX_RETRY_NANOS, checkpoint.retryDelayNanos * 2);
    }
}
