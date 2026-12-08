package net.methanium.veiled.infrastructure.world.preparation;

import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.CancellationException;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.TimeUnit;
import java.util.function.Consumer;
import java.util.function.Function;
import net.methanium.veiled.Veiled;
import net.methanium.veiled.debug.performance.PerformanceRegistry;
import net.methanium.veiled.debug.performance.PerformanceStage;
import net.methanium.veiled.debug.performance.PerformanceTimer;
import net.methanium.veiled.infrastructure.lifecycle.ReleaseState;
import net.methanium.veiled.infrastructure.lifecycle.ReleaseStatus;
import net.methanium.veiled.infrastructure.lifecycle.ResourceCleanup;
import net.methanium.veiled.infrastructure.world.PublishedMatchSource;
import net.methanium.veiled.infrastructure.world.ResolvedMatchSource;
import net.methanium.veiled.infrastructure.world.WorldPurpose;
import net.methanium.veiled.infrastructure.world.WorldSource;
import net.methanium.veiled.infrastructure.world.WorldState;
import net.methanium.veiled.infrastructure.world.api.RuntimeCreation;
import net.methanium.veiled.infrastructure.world.hosting.RuntimeWorldAcquisition;
import net.methanium.veiled.infrastructure.world.runtime.DynamicDimensionBackend;
import net.methanium.veiled.infrastructure.world.storage.IoCancellation;
import net.methanium.veiled.infrastructure.world.storage.IoProgress;
import net.methanium.veiled.infrastructure.world.worker.OwnerResultMailbox;
import net.methanium.veiled.infrastructure.world.worker.WorldIoExecutor;
import net.methanium.veiled.map.model.MapDefinition;
import net.methanium.veiled.map.runtime.RuntimeMap;
import net.methanium.veiled.server.runtime.RetryPolicy;
import net.methanium.veiled.server.runtime.VeiledOperationException;
import net.methanium.veiled.server.runtime.ServerThreadExecutor;
import net.minecraft.server.MinecraftServer;

public final class RuntimeCreator {
    private final MinecraftServer server;
    private final java.util.concurrent.Executor serverTasks;
    private final RuntimeWorldAcquisition acquisition;
    private final DynamicDimensionBackend backend;
    private final WorldIoExecutor artifactIo;
    private final RuntimeArtifactResidency residency;
    private final RuntimeRetirements.WorkSettlements work;
    private final Map<String, ResolvedMatchSource> runtimeSources;
    private final Function<RuntimeMap, RuntimeRetirements.Admission> retire;
    private final Set<Creation> active = new HashSet<>();

    RuntimeCreator(MinecraftServer server, RuntimeWorldAcquisition acquisition, DynamicDimensionBackend backend,
            WorldIoExecutor artifactIo, RuntimeArtifactResidency residency, RuntimeRetirements.WorkSettlements work,
            Map<String, ResolvedMatchSource> runtimeSources, Function<RuntimeMap, RuntimeRetirements.Admission> retire) {
        this.server = server;
        this.serverTasks = ServerThreadExecutor.duringShutdown(server);
        this.acquisition = acquisition;
        this.backend = backend;
        this.artifactIo = artifactIo;
        this.residency = residency;
        this.work = work;
        this.runtimeSources = runtimeSources;
        this.retire = retire;
    }

    RuntimeCreation open(String id, WorldPurpose purpose, UUID owner, MapDefinition map,
            WorldSource source, Runnable rejected) {
        var creation = new Creation(id, rejected, ignored -> {});
        if (source instanceof WorldSource.Template template && template.store() == null)
            creation.verifyTemplate(purpose, owner, map, template);
        else creation.acquire(purpose, owner, map, source, false);
        return creation;
    }

    RuntimeCreation open(String id, WorldPurpose purpose, UUID owner, MapDefinition map,
            PublishedMatchSource publication, Path staging, boolean matchVariant,
            boolean keepSource, Runnable rejected) {
        var creation = new Creation(id, rejected, ignored -> {});
        creation.materialize(purpose, owner, map, publication, staging, resolved -> resolved.worldSource(matchVariant), keepSource, false);
        return creation;
    }

    public RuntimeCreation openMatch(String id, MapDefinition map, WorldSource source, Consumer<IoProgress> progress) {
        var creation = new Creation(id, () -> {}, progress);
        creation.acquire(WorldPurpose.MATCH, null, map, source, false);
        return creation;
    }

    public RuntimeCreation openMatch(String id, MapDefinition map, ResolvedMatchSource source, Consumer<IoProgress> progress) {
        Creation creation;
        try {
            creation = new Creation(id, () -> {}, progress);
        } catch (RuntimeException | Error failure) {
            ResourceCleanup.closeAfterFailure(() -> residency.retireSource(source), failure);
            throw failure;
        }

        creation.source = source;
        try {
            creation.acquire(WorldPurpose.MATCH, null, map, source.worldSource(source.hasMatchTemplate()), true);
        } catch (RuntimeException failure) {
            creation.failBeforeClone(failure);
        }
        return creation;
    }

    public RuntimeCreation openMatch(String id, MapDefinition map, PublishedMatchSource source, Path staging,
            Consumer<IoProgress> progress) {
        var creation = new Creation(id, () -> {}, progress);
        creation.materialize(WorldPurpose.MATCH, null, map, source, staging,
            resolved -> resolved.worldSource(resolved.hasMatchTemplate()), true, true);
        return creation;
    }

    CompletableFuture<RuntimeMap> deliver(RuntimeCreation creation) {
        var delivered = new CompletableFuture<RuntimeMap>();
        delivered.whenComplete((ignored, failure) -> {
            if (delivered.isCancelled()) serverTasks.execute(creation::cancel);
        });
        creation.result().whenCompleteAsync((result, failure) -> {
            if (failure != null) delivered.completeExceptionally(failure);
            else if (delivered.isCancelled()) creation.cancel();
            else {
                try {
                    ((Creation) creation).deliverTo(delivered);
                } catch (RuntimeException rejected) {
                    delivered.completeExceptionally(rejected);
                }
            }
        }, serverTasks);
        return delivered;
    }

    void cancelAll() {
        for (var creation : List.copyOf(active)) creation.cancel();
    }

    boolean settled() {
        active.removeIf(creation -> {
            creation.retryRetirementAdmission();
            if (creation.settled.state() != java.util.concurrent.Future.State.SUCCESS) return false;
            if (!creation.attached) work.forget(creation.id);
            return true;
        });
        return active.isEmpty();
    }

    private final class Creation implements RuntimeCreation {
        private final String id;
        private final Runnable rejected;
        private final Consumer<IoProgress> progress;
        private final CompletableFuture<RuntimeMap> result = new CompletableFuture<>();
        private final CompletableFuture<Void> workersFinished = new CompletableFuture<>();
        private final CompletableFuture<Void> quiesced = new CompletableFuture<>();
        private final CompletableFuture<Void> cloneSettled = new CompletableFuture<>();
        private final CompletableFuture<Void> ownerFinished = new CompletableFuture<>();
        private final CompletableFuture<Void> settled = new CompletableFuture<>();
        private final List<CompletableFuture<Void>> cleanup = Collections.synchronizedList(new ArrayList<>());
        private OwnerResultMailbox<ResolvedMatchSource> materialization;
        private ResolvedMatchSource source;
        private RuntimeMap runtime;
        private volatile RuntimeRetirements.Admission retirement;
        private volatile ReleaseStatus admissionStatus;
        private volatile ReleaseStatus cleanupFailure;
        private long retryAdmissionAt;
        private int admissionFailures;
        private boolean retiring;
        private boolean attached;
        private boolean taken;
        private boolean cancelled;

        Creation(String id, Runnable rejected, Consumer<IoProgress> progress) {
            this.id = id;
            this.rejected = rejected;
            this.progress = progress;
            work.retain(id, this, quiesced);
            active.add(this);
            observeCleanup("creation work", quiesced);
            observeCleanup("clone ownership", cloneSettled);
            CompletableFuture.allOf(quiesced, cloneSettled, ownerFinished).thenRun(() -> settled.complete(null));
        }

        private void observeCleanup(String stage, CompletableFuture<Void> receipt) {
            receipt.whenComplete((ignored, failure) -> {
                if (failure != null) {
                    cleanupFailure = new ReleaseStatus(id, stage, ReleaseState.BLOCKED, 1, System.nanoTime(), failure.toString());
                }
            });
        }

        void verifyTemplate(WorldPurpose purpose, UUID owner, MapDefinition map, WorldSource.Template template) {
            backend.templateStateAsync(template.templateId(), template.revision(), template.allowLegacyEditor())
                .whenCompleteAsync((state, failure) -> {
                    if (cancelled || failure != null || state == WorldState.FAILED || state == WorldState.UNAVAILABLE) {
                        cloneSettled.complete(null);
                        if (cancelled) failure = new CancellationException("Runtime creation cancelled");
                        if (failure == null) failure = VeiledOperationException.translated("error.veiled.map.missing_template",
                            map.id(), template.templateId() + "@" + template.revision());
                        finish(null, failure, false, null);
                    } else if (state == WorldState.PENDING) {
                        verifyTemplate(purpose, owner, map, template);
                    } else {
                        acquire(purpose, owner, map, template, false);
                    }
                }, serverTasks);
        }

        void materialize(WorldPurpose purpose, UUID owner, MapDefinition map, PublishedMatchSource publication,
                Path staging, Function<ResolvedMatchSource, WorldSource> worldSource, boolean keepSource,
                boolean requireCurrent) {
            var cancellation = new IoCancellation(() -> false, progress);
            WorldIoExecutor.CancellableSubmission<ResolvedMatchSource> submitted;
            try {
                cancellation.report("materialize", IoProgress.State.QUEUED);
                var stage = PerformanceStage.TEMPLATE_COPY;
                long enqueued = System.nanoTime();
                submitted = artifactIo.submitCancellable(() -> {
                    PerformanceRegistry.shared.recordQueueWait(stage, System.nanoTime() - enqueued);
                    return PerformanceTimer.measure(stage, () -> {
                        cancellation.report("materialize", IoProgress.State.RUNNING);
                        if (requireCurrent) publication.requireCurrent();
                        var resolved = publication.materialize(staging, cancellation,
                            resource -> cleanup.add(residency.retireCleanupTracked(resource)));
                        try {
                            if (requireCurrent) publication.requireCurrent();
                            return resolved;
                        } catch (java.io.IOException | RuntimeException | Error failure) {
                            discardSource(resolved);
                            throw failure;
                        }
                    });
                }, () -> {
                    cancellation.request();
                    cancellation.report("materialize", IoProgress.State.CANCELLING);
                }, this::discardSource);
                submitted.completion().whenComplete((ignored, failure) ->
                    PerformanceRegistry.shared.recordWall(stage, System.nanoTime() - enqueued));
            } catch (RuntimeException failure) {
                failBeforeClone(failure);
                return;
            }
            var mailbox = new OwnerResultMailbox<>(submitted, this::discardSource);
            materialization = mailbox;
            mailbox.workerReturned().thenApplyAsync(ignored -> mailbox.takeAfterWorkerReturned(), serverTasks)
                .thenCompose(offered -> mailbox.settled().handle((ignored, failure) -> {
                    return new OwnerResultMailbox.Result<>(offered, failure);
                }))
                .whenCompleteAsync((outcome, failure) -> {
                    var offered = outcome == null ? null : outcome.value();
                    Throwable mailboxFailure = outcome == null ? failure : outcome.failure();
                    failure = mailboxFailure;
                    if (offered != null) {
                        source = offered.value();
                        if (failure == null) failure = offered.failure();
                    }
                    materialization = null;
                    if (failure != null || cancelled || offered == null) {
                        cloneSettled.complete(null);
                        finish(null, failure == null ? new CancellationException("Runtime creation cancelled") : failure,
                            false, mailboxFailure);
                        return;
                    }
                    try {
                        acquire(purpose, owner, map, worldSource.apply(source), keepSource);
                    } catch (RuntimeException invalidSource) {
                        cloneSettled.complete(null);
                        finish(null, invalidSource, false, null);
                    }
                }, serverTasks);
        }

        void acquire(WorldPurpose purpose, UUID owner, MapDefinition map, WorldSource worldSource, boolean keepSource) {
            try {
                var clone = acquisition.acquireOwned(id, purpose, owner, map, worldSource, progress);
                clone.settled().whenComplete((ignored, failure) -> complete(cloneSettled, failure));
                clone.result().whenComplete((runtime, failure) -> clone.quiesced()
                    .whenCompleteAsync((ignored, workFailure) -> finish(runtime, failure, keepSource, workFailure), serverTasks));
            } catch (RuntimeException failure) {
                failBeforeClone(failure);
            }
        }

        private void failBeforeClone(Throwable failure) {
            cloneSettled.complete(null);
            finish(null, failure, false, null);
        }

        private void discardSource(ResolvedMatchSource unclaimed) {
            cleanup.add(residency.retireSourceTracked(unclaimed));
        }

        private void finish(RuntimeMap completed, Throwable failure, boolean keepSource, Throwable workFailure) {
            workersFinished.complete(null);
            attached = completed != null;
            runtime = completed;
            if (failure == null) failure = workFailure;
            try {
                if (source != null) {
                    if (failure == null && !cancelled && attached && completed.purpose() == WorldPurpose.MATCH
                            && source.opticalHints() != null) {
                        source.opticalHints().attach(completed.level());
                    }
                    if (keepSource && attached) {
                        if (runtimeSources.putIfAbsent(id, source) != null)
                            throw new IllegalStateException("Runtime source already attached: " + id);
                    } else {
                        discardSource(source);
                    }
                    source = null;
                }
                if (runtime == null) rejected.run();
            } catch (RuntimeException cleanupFailure) {
                cleanup.add(CompletableFuture.failedFuture(cleanupFailure));
                if (failure == null) failure = cleanupFailure;
                else failure.addSuppressed(cleanupFailure);
            }
            if (workFailure != null) cleanup.add(CompletableFuture.failedFuture(workFailure));
            CompletableFuture.allOf(cleanup.toArray(CompletableFuture[]::new))
                .whenComplete((ignored, cleanupFailure) -> complete(quiesced, cleanupFailure));

            if (failure != null) result.completeExceptionally(failure);
            else if (cancelled) result.completeExceptionally(new CancellationException("Runtime creation cancelled"));
            else result.complete(runtime);
            if (runtime == null) ownerFinished.complete(null);
            else if (cancelled || failure != null) retireUnclaimed();
        }

        @Override public String runtimeId() { return id; }
        @Override public CompletableFuture<RuntimeMap> result() { return result.copy(); }
        @Override public CompletableFuture<Void> workersFinished() { return workersFinished.copy(); }
        @Override public CompletableFuture<Void> quiesced() { return quiesced.copy(); }
        @Override public CompletableFuture<Void> settled() { return settled.copy(); }
        @Override public java.util.concurrent.Future.State settlementState() { return settled.state(); }

        @Override public Optional<ReleaseStatus> releaseStatus() {
            if (cleanupFailure != null) return Optional.of(cleanupFailure);
            var admitted = retirement;
            return Optional.ofNullable(admitted == null ? admissionStatus : admitted.status());
        }

        @Override public RuntimeMap take() {
            var claimed = claim();
            runtime = null;
            ownerFinished.complete(null);
            return claimed;
        }

        private void deliverTo(CompletableFuture<RuntimeMap> delivered) {
            var claimed = claim();
            if (delivered.complete(claimed)) {
                runtime = null;
                ownerFinished.complete(null);
            } else {
                retireUnclaimed();
            }
        }

        private RuntimeMap claim() {
            if (!server.isSameThread()) throw new IllegalStateException("Runtime creation requires the server thread");
            if (cancelled || taken || retiring || !result.isDone()) throw new IllegalStateException("Runtime cannot be taken: " + id);
            var claimed = result.join();
            taken = true;
            return claimed;
        }

        @Override public void cancel() {
            if (!server.isSameThread()) throw new IllegalStateException("Runtime creation requires the server thread");
            if (taken || cancelled) return;
            cancelled = true;
            if (materialization != null) materialization.close();
            backend.cancelClone(id);
            result.completeExceptionally(new CancellationException("Runtime creation cancelled"));
            if (runtime != null) retireUnclaimed();
        }

        private void retireUnclaimed() {
            retiring = true;
            retryRetirementAdmission();
        }

        private void retryRetirementAdmission() {
            if (!retiring || runtime == null || System.nanoTime() - retryAdmissionAt < 0 && admissionFailures != 0) return;
            try {
                retirement = retire.apply(runtime);
            } catch (RuntimeException failure) {
                admissionFailures++;
                retryAdmissionAt = System.nanoTime() + TimeUnit.MILLISECONDS.toNanos(50 * RetryPolicy.ancillaryDelay(admissionFailures - 1));
                admissionStatus = new ReleaseStatus(id, "admit retirement", ReleaseState.RETRYABLE_FAILURE,
                    admissionFailures, System.nanoTime(), failure.toString());
                if (RetryPolicy.shouldLog(admissionFailures, 0, 0)) {
                    Veiled.LOGGER.warn("Could not admit retirement for unclaimed runtime {}", id, failure);
                }
                return;
            }

            runtime = null;
            retirement.settled().thenRun(() -> ownerFinished.complete(null));
        }
    }

    private static void complete(CompletableFuture<Void> receipt, Throwable failure) {
        if (failure == null) receipt.complete(null);
        else receipt.completeExceptionally(failure);
    }
}
