package net.methanium.veiled.server.runtime;

import net.methanium.veiled.game.session.state.*;

import net.methanium.veiled.server.*;

import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.function.BooleanSupplier;
import java.util.function.IntSupplier;
import java.util.function.Supplier;
import net.methanium.veiled.game.session.state.GameSession;
import net.methanium.veiled.infrastructure.world.api.WorldDiagnostics;
import net.methanium.veiled.map.runtime.MapEditorWorldController;
import net.methanium.veiled.map.persistence.MapSaveRecovery;
import net.methanium.veiled.server.lifecycle.MatchRuntimeOwner;

public final class RuntimeDiagnostics {
    public record OperationalStatus(Map<String, Integer> failures, String lastFailure, UUID faultedMatchId, String faultedMatchReason) {}
    private final WorldDiagnostics worldHost;
    private final MapEditorWorldController editorWorlds;
    private final MapPreviewCoordinator previews;
    private final MapSaveRecovery recovery;
    private final MatchStartupCoordinator startup;
    private final MatchShutdownCoordinator shutdown;
    private final Supplier<GameSession> session;
    private final Supplier<MatchRuntimeOwner.Access.Lifecycle> lifecycle;
    private final BooleanSupplier waiting;
    private final IntSupplier queuedTasks;
    private final Supplier<OperationalStatus> operationalStatus;
    private MatchRuntimeOwner.Access.Lifecycle lastLifecycle;
    private long lifecycleRevision;

    public RuntimeDiagnostics(WorldDiagnostics worldHost, MapEditorWorldController editorWorlds, MapPreviewCoordinator previews,
            MapSaveRecovery recovery, MatchStartupCoordinator startup, MatchShutdownCoordinator shutdown,
            Supplier<GameSession> session, Supplier<MatchRuntimeOwner.Access.Lifecycle> lifecycle,
            BooleanSupplier waiting, IntSupplier queuedTasks, Supplier<OperationalStatus> operationalStatus) {
        this.worldHost = worldHost; this.editorWorlds = editorWorlds; this.previews = previews; this.recovery = recovery;
        this.startup = startup; this.shutdown = shutdown; this.session = session; this.lifecycle = lifecycle; this.waiting = waiting;
        this.queuedTasks = queuedTasks; this.operationalStatus = operationalStatus;
    }

    public net.methanium.veiled.debug.performance.PerformanceRegistry performance() {
        return net.methanium.veiled.debug.performance.PerformanceRegistry.shared;
    }
    public java.util.concurrent.CompletableFuture<java.nio.file.Path> exportPerformance(
            net.methanium.veiled.debug.performance.PerformanceSnapshot snapshot) {
        var directory = net.fabricmc.loader.api.FabricLoader.getInstance().getGameDir().resolve("debug/veiled/performance");
        return worldHost.submitArtifact(net.methanium.veiled.debug.performance.PerformanceStage.DEFERRED_CLEANUP,
            () -> net.methanium.veiled.debug.performance.PerformanceReportWriter.write(directory, snapshot));
    }
    public List<String> memoryDiagnostics() {
        var operational = operationalStatus.get();
        List<String> lines = new java.util.ArrayList<>(net.methanium.veiled.debug.MemoryDiagnostics.jvmLines());
        var worlds = worldHost.diagnostics();
        var backend = worlds.backend();
        var editors = editorWorlds.diagnostics();
        var preview = previews.diagnostics();
        var match = lifecycle.get();
        if (!match.equals(lastLifecycle)) {
            lastLifecycle = match;
            lifecycleRevision++;
        }
        lines.add("match lifecycle revision=" + lifecycleRevision + ", " + match
            + ", pending-start=" + startup.matchPreparationProgress().isPresent());
        shutdown.terminationStatus().ifPresent(termination -> lines.add("match release " + termination));
        lines.add("shutdown detached-cleanups=" + shutdown.pendingDetachedCleanupCount());
        lines.add("operational tick failures=" + operational.failures() + ", last failure=" + operational.lastFailure());
        if (operational.faultedMatchId() != null) lines.add("faulted match=" + operational.faultedMatchId() + ", reason=" + operational.faultedMatchReason());
        startup.matchPreparationProgress().ifPresent(progress -> lines.add("match preparation stage=" + progress.stage()
            + ", state=" + progress.state() + ", unit=" + progress.unit()
            + ", progress=" + progress.completed() + "/" + progress.total() + ", detail=" + progress.detail()));
        lines.add("world-host leases=" + worlds.leases() + ", match=" + worlds.matchLeases()
            + ", editor=" + worlds.editorLeases() + ", preview=" + worlds.previewLeases() + ", lobby=" + worlds.lobbyLeases()
            + ", preparation=" + worlds.preparationLeases());
        lines.add("acoustic jobs=" + worlds.acousticJobs() + ", cache=" + worlds.acousticCache());
        var navigation = worlds.navigation();
        lines.add("navigation encoded bytes=" + navigation.encodedBytes() + ", graph units=" + navigation.graphUnits()
            + ", scratch units=" + navigation.temporaryUnits() + ", pending artifact loads=" + worlds.pendingArtifactLoads());
        lines.add("backend active=" + backend.activeRuntimes() + ", preparing=" + backend.preparingRuntimes()
            + ", snapshots=" + backend.sourceSnapshots() + ", registered-runtime-levels="
             + backend.registeredRuntimeLevels() + ", released-awaiting-gc=" + backend.releasedAwaitingCollection());
        for (var retirement : worlds.retirements()) {
            lines.add("retirement " + retirement.runtimeId() + " stage=" + retirement.stage() + ", blocker=" + retirement.blocker()
                + ", blocked tick=" + retirement.firstBlockedTick() + ", progress tick=" + retirement.lastProgressTick()
                + ", release=" + retirement.release());
        }
        lines.add("backend recovery=" + backend.recoveryState() + ", map-recovery=" + recovery.report());
        var active = session.get();
        if (active != null) {
            if (active.host() instanceof net.methanium.veiled.server.match.MinecraftMatchHost host) {
                host.activePhaseDiagnostics().ifPresent(lines::add);
            }
            var resolution = active.resolution();
            lines.add("resolution state=" + resolution.status() + ", batches=" + resolution.pendingBatches()
                + ", events=" + resolution.cascadeEvents() + ", candidates=" + resolution.cascadeCandidates()
                + ", failure=" + resolution.failure());
            lines.add("views " + active.views().diagnostics());
        }
        lines.add("editor pending=" + editors.pending() + ", active=" + editors.active() + ", deferred=" + editors.deferred());
        lines.addAll(editorWorlds.saveDiagnostics());
        lines.add("preview pending=" + preview.pending() + ", active=" + preview.active()
            + ", deferred=" + preview.deferred() + ", cancelled=" + preview.cancelled());
        lines.add("next-tick queued=" + queuedTasks.getAsInt());
        for (var runtime : backend.runtimes()) {
            lines.add("runtime " + runtime.id() + " state=" + runtime.releaseState() + ", players=" + runtime.players()
                + ", loaded-chunks=" + runtime.loadedChunks() + ", active-tickets=" + runtime.activeTickets()
                + (runtime.flushStage() == null ? "" : ", flush=" + runtime.flushStage()));
        }
        return List.copyOf(lines);
    }

    public void verifyWaitingOwnership(String reason) {
        if (!net.methanium.veiled.debug.MemoryDiagnostics.enabled() || !waiting.getAsBoolean()) return;
        var diagnostics = worldHost.diagnostics();
        if (diagnostics.matchLeases() != 0) {
            net.methanium.veiled.Veiled.LOGGER.error("[MEM] {}: waiting state still owns {} match runtime(s)",
                reason, diagnostics.matchLeases());
        }
        var backend = diagnostics.backend();
        if (backend.registeredRuntimeLevels() != backend.activeRuntimes()) {
            net.methanium.veiled.Veiled.LOGGER.error(
                "[MEM] {}: backend active runtime count {} differs from registered runtime-level count {}",
                reason, backend.activeRuntimes(), backend.registeredRuntimeLevels());
        }
        if (diagnostics.preparationLeases() != 0 && diagnostics.leases() == 0) {
            net.methanium.veiled.Veiled.LOGGER.error("[MEM] {}: {} preparation lease(s) exist without world leases",
                reason, diagnostics.preparationLeases());
        }
    }






}
