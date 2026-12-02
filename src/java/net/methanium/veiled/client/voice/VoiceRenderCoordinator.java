package net.methanium.veiled.client.voice;

import de.maxhenkel.voicechat.voice.client.ClientManager;
import java.util.HashMap;
import java.util.HashSet;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.function.Predicate;
import net.methanium.veiled.client.diagnostics.ClientDiagnostics;
import net.methanium.veiled.client.performance.ClientPerformancePolicy;
import net.methanium.veiled.client.performance.WorkSlice;
import net.methanium.veiled.client.voice.geometry.*;
import net.methanium.veiled.debug.client.DiagnosticFailurePoint;
import net.methanium.veiled.debug.client.DiagnosticStage;
import net.methanium.veiled.infrastructure.acoustic.runtime.AcousticListeningProfile;
import net.methanium.veiled.infrastructure.voice.ClientVoiceListeningState;
import net.methanium.veiled.infrastructure.voice.VoiceTelemetry;
import net.minecraft.client.Minecraft;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.core.BlockPos;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.level.ClipContext;
import net.minecraft.world.phys.HitResult;
import net.minecraft.world.phys.Vec3;
import net.minecraft.world.phys.shapes.CollisionContext;

public final class VoiceRenderCoordinator implements AutoCloseable {
    private static final ClientPerformancePolicy POLICY = ClientPerformancePolicy.DEFAULT;
    private static final int CURSOR_SLOTS = Math.max(1, Integer.getInteger("veiled.voice.cursorSlots", 4));
    private static final int CURSOR_ENTRIES = Math.max(1, Integer.getInteger("veiled.voice.cursorEntries", 262144));
    public record Diagnostic(VoicePathSolver.Status status, VoicePath path, long revision,
                             int expandedNodes, long solveNanos, double speakerAlignment,
                             double listenerAlignment, String cache) {}
    private record Request(UUID speaker, long generation, long lease, long revision, Vec3 source, Vec3 listener,
                           VoiceGeometrySnapshot geometry, AcousticListeningProfile profile, long endpointsObservedNanos,
                           long geometryCapturedNanos) {}
    private record Search(Request request, VoicePathSolver.Cursor cursor) {}
    private record Completed(Search search, VoicePathSolver.Step step, long finishedNanos) {}
    private record Wait(Vec3 source, Vec3 listener, BlockPos from, BlockPos through) {
        Wait(Request request) {
            this(request.source(), request.listener(), request.geometry().origin(),
                request.geometry().origin().offset(request.geometry().width() - 1, request.geometry().height() - 1,
                    request.geometry().depth() - 1));
        }

        boolean contains(BlockPos cell) {
            return cell.getX() >= from.getX() && cell.getX() <= through.getX()
                && cell.getY() >= from.getY() && cell.getY() <= through.getY()
                && cell.getZ() >= from.getZ() && cell.getZ() <= through.getZ();
        }

        boolean overlapsChunk(int x, int z) {
            return x >= (from.getX() >> 4) && x <= (through.getX() >> 4)
                && z >= (from.getZ() >> 4) && z <= (through.getZ() >> 4);
        }
    }
    private final VoiceSpatialState state;
    private final VoiceSpatialSettings settings;
    private final VoicePathCache cache = new VoicePathCache();
    private final VoiceGeometryCache sharedGeometry = new VoiceGeometryCache(262144);
    private final ExecutorService worker;
    private final Map<UUID, Diagnostic> diagnostics = new HashMap<>();
    private final Map<UUID, String> invalidation = new HashMap<>();
    private final Map<UUID, Long> lastScheduled = new HashMap<>();
    private final Map<UUID, Integer> paddingBySpeaker = new HashMap<>();
    private final Map<UUID, Search> yielded = new HashMap<>();
    private final Map<UUID, Wait> waiting = new HashMap<>();
    private Set<UUID> currentSpeakers = Set.of();
    private final Map<UUID, VoiceRenderParameters> acceptedPresentation = new HashMap<>();
    private final VoiceVisibilityChecks visibility = new VoiceVisibilityChecks();
    private final VoiceGeometryChanges dirtyGeometry = new VoiceGeometryChanges(POLICY.voiceDirtyCells(), POLICY.voiceDirtyChunks());
    private final Set<UUID> fenced = new HashSet<>();
    private final Map<UUID, Long> leases = new HashMap<>();
    private long nextLease;
    private ClientLevel level;
    private AcousticListeningProfile profile = AcousticListeningProfile.PARTICIPANT;
    private long generation, revision;
    private VoiceSceneCapture capture;
    private UUID capturingSpeaker;
    private Vec3 capturedSource, capturedListener;
    private long captureStartedNanos;
    private Future<Completed> pending;
    private Request pendingRequest;
    private long captureNanos;
    private long cacheHits, cacheMisses;
    private long lastSolverFailureLog;

    public VoiceRenderCoordinator(VoiceSpatialState state, VoiceSpatialSettings settings) {
        this(state, settings, Executors.newSingleThreadExecutor(Thread.ofVirtual().name("veiled-voice-acoustics-", 0).factory()));
    }

    VoiceRenderCoordinator(VoiceSpatialState state, VoiceSpatialSettings settings, ExecutorService worker) {
        this.state = state;
        this.settings = settings;
        this.worker = worker;
    }

    public void tick(Minecraft client, Set<UUID> speakers, boolean enabled) {
        var requested = ClientVoiceListeningState.profile();
        var currentProfile = requested == null ? AcousticListeningProfile.PARTICIPANT : requested;
        if (profile != currentProfile) { reset(); profile = currentProfile; }
        if (level != client.level) {
            reset();
            level = client.level;
        }
        if (level == null || client.player == null || !enabled) {
            if (pending != null || capture != null || !diagnostics.isEmpty() || !acceptedPresentation.isEmpty()
                    || !currentSpeakers.isEmpty()) reset();
            state.clear();
            return;
        }
        var active = new HashMap<UUID, Player>();
        for (UUID id : speakers) {
            var speaker = level.getPlayerByUUID(id);
            if (speaker != null && speaker != client.player) active.put(id, speaker);
        }
        reconcileSpeakers(active.keySet());
        boolean drained = dirtyGeometry.drain(new WorkSlice(POLICY.voiceInvalidationUnits(),
            POLICY.voiceInvalidationNanos(), System::nanoTime), sharedGeometry);
        if (drained) fenced.clear();
        acceptCompleted();

        // Use exactly SVC's camera transform, including spectator and free-camera policy.
        var camera = ClientManager.getCameraState();
        Vec3 listener = camera.position();
        var forward = camera.forward();
        Vec3 listenerForward = new Vec3(forward.x(), forward.y(), forward.z());
        long endpointsObserved = System.nanoTime();
        var published = new HashMap<UUID, VoiceRenderParameters>();
        var needingWork = new HashMap<UUID, Vec3>();
        var ordered = currentSpeakers.stream().sorted().toList();
        var sources = new HashMap<UUID, Vec3>();
        for (UUID id : ordered) {
            Vec3 source = active.get(id).getEyePosition();
            sources.put(id, source);
            var search = yielded.get(id);
            if (search != null && !nearby(search.request().source(), search.request().listener(), source, listener)) {
                yielded.remove(id);
            }
            var wait = waiting.get(id);
            if (wait != null && !nearby(wait.source(), wait.listener(), source, listener)) waiting.remove(id);
            if (drained && !profile.transmitsThroughPortalPanels()) {
                visibility.observe(id, source, listener, endpointsObserved, leases.get(id));
            }
        }
        if (drained) {
            visibility.advance(new WorkSlice(POLICY.voiceVisibilityCells(), POLICY.voiceVisibilityNanos(), System::nanoTime),
                this::clearSegment);
        }
        for (UUID id : ordered) {
            var speaker = active.get(id);
            Vec3 source = sources.get(id);
            if (visibility.current(id, source, listener, leases.get(id)) == VoiceVisibilityChecks.Visibility.CLEAR) {
                yielded.remove(id);
                waiting.remove(id);
                double length = source.distanceTo(listener);
                double directional = VoiceDirectionality.combinedGain(source, speaker.getLookAngle(), listener,
                    listenerForward, listener, source, settings.direction());
                long observed = visibility.observedNanos(id);
                published.put(id, new VoiceRenderParameters(source, length, 1, directional, leases.get(id), 0, "direct", observed, observed));
                continue;
            }
            var entry = cache.get(id);
            boolean valid = entry != null && entry.matches(generation, source, listener, settings.movementThreshold())
                && !invalidation.containsKey(id) && endpointsClear(entry, source, listener, profile);
            if (!valid && !waiting.containsKey(id)) needingWork.put(id, source);
            if (valid) cacheHits++;
            if (valid) yielded.remove(id);
            if (!valid && profile.transmitsThroughPortalPanels()) continue;
            // Keep the accepted source stationary while a replacement is calculated.
            // The audio adapter fades between accepted topologies instead of panning through a wall.
            if (entry == null || entry.worldGeneration() != generation
                    || invalidation.containsKey(id) && !invalidation.get(id).equals("movement")) continue;
            var path = entry.result().path();
            Vec3 apparent = path == null || path.direct() ? source : path.apparentSource();
            Vec3 first = path == null || path.direct() ? listener : path.firstWaypoint();
            double length = path == null || path.direct() ? source.distanceTo(listener)
                : path.pathLength() - entry.speaker().distanceTo(first) - entry.listener().distanceTo(path.points().get(path.points().size() - 2))
                    + source.distanceTo(first) + listener.distanceTo(path.points().get(path.points().size() - 2));
            double directional = VoiceDirectionality.combinedGain(source, speaker.getLookAngle(), listener,
                listenerForward, first, apparent, settings.direction());
            published.put(id, new VoiceRenderParameters(apparent, Math.max(0, length),
                path == null ? settings.obstructedGain() : path.transmissionGain(), directional,
                entry.geometryRevision(), path == null ? -1 : path.routeId(), path == null ? "blocked" : path.routeKey(),
                entry.endpointsObservedNanos(), entry.geometryCapturedNanos(), path == null || !path.crossedPanels().isEmpty()));
            if (settings.debug()) diagnostics.put(id, new Diagnostic(entry.result().status(), path, entry.geometryRevision(),
                entry.result().expandedNodes(), entry.result().solveNanos(),
                VoiceDirectionality.alignment(speaker.getLookAngle(), first.subtract(source)),
                VoiceDirectionality.alignment(listenerForward, apparent.subtract(listener)),
                valid ? "hit" : "pending: " + invalidation.getOrDefault(id, "movement")));
        }
        acceptedPresentation.clear();
        acceptedPresentation.putAll(published);
        state.publish(published);
        Set<UUID> eligible = yielded.size() < CURSOR_SLOTS ? needingWork.keySet() : yielded.keySet();
        UUID nextSpeaker = leastRecentlyScheduled(eligible, lastScheduled);
        Vec3 nextSource = nextSpeaker == null ? null : needingWork.get(nextSpeaker);
        if (drained && capture == null && pending == null && nextSpeaker != null) {
            var search = yielded.remove(nextSpeaker);
            var previous = cache.get(nextSpeaker);
            if (search != null) {
                submit(search);
            } else if (previous != null && !paddingBySpeaker.containsKey(nextSpeaker) && !invalidation.containsKey(nextSpeaker)
                    && interior(previous.scene(), nextSource) && interior(previous.scene(), listener)) {
                submit(nextSpeaker, nextSource, listener, previous.scene(), previous.result().path(),
                    endpointsObserved, previous.geometryCapturedNanos());
            } else {
                capture = new VoiceSceneCapture(nextSource, listener,
                    paddingBySpeaker.getOrDefault(nextSpeaker, settings.capturePadding()), settings.maximumSpan(), sharedGeometry);
                capturingSpeaker = nextSpeaker;
                capturedSource = nextSource;
                capturedListener = listener;
                captureStartedNanos = endpointsObserved;
            }
            lastScheduled.put(nextSpeaker, System.nanoTime());
            cacheMisses++;
        }
        if (drained && capture != null) advanceCapture();
    }

    void reconcileSpeakers(Set<UUID> speakers) {
        currentSpeakers = Set.copyOf(speakers);
        leases.keySet().retainAll(speakers);
        for (UUID id : speakers) leases.computeIfAbsent(id, ignored -> ++nextLease);
        if (capture != null && !speakers.contains(capturingSpeaker)) discardCapture();
        cache.retain(speakers);
        diagnostics.keySet().retainAll(speakers);
        invalidation.keySet().retainAll(speakers);
        lastScheduled.keySet().retainAll(speakers);
        paddingBySpeaker.keySet().retainAll(speakers);
        yielded.keySet().retainAll(speakers);
        waiting.keySet().retainAll(speakers);
        acceptedPresentation.keySet().retainAll(speakers);
        visibility.retain(speakers);
    }

    static UUID leastRecentlyScheduled(Set<UUID> candidates, Map<UUID, Long> scheduled) {
        return candidates.stream().min(java.util.Comparator
            .comparingLong((UUID id) -> scheduled.getOrDefault(id, Long.MIN_VALUE))
            .thenComparing(UUID::toString)).orElse(null);
    }

    private boolean clearSegment(Vec3 from, Vec3 to) {
        var first = BlockPos.containing(from);
        var last = BlockPos.containing(to);
        return !level.isOutsideBuildHeight(first) && !level.isOutsideBuildHeight(last)
            && level.hasChunk(first.getX() >> 4, first.getZ() >> 4)
            && level.hasChunk(last.getX() >> 4, last.getZ() >> 4)
            && level.clip(new ClipContext(from, to, ClipContext.Block.COLLIDER,
                ClipContext.Fluid.NONE, CollisionContext.empty())).getType() == HitResult.Type.MISS;
    }

    private static boolean interior(VoiceGeometrySnapshot scene, Vec3 position) {
        var pos = BlockPos.containing(position);
        return scene.contains(pos.offset(-2, -2, -2)) && scene.contains(pos.offset(2, 2, 2));
    }

    private static boolean endpointsClear(VoicePathCache.Entry entry, Vec3 source, Vec3 listener,
            AcousticListeningProfile profile) {
        if (entry.speaker().equals(source) && entry.listener().equals(listener)) return true;
        if (profile.transmitsThroughPortalPanels()) return false;
        var path = entry.result().path();
        if (path == null) return true;
        if (path.direct()) return AcousticVisibility.test(entry.scene(), source, listener) == AcousticVisibility.Visibility.CLEAR;
        return AcousticVisibility.test(entry.scene(), source, path.firstWaypoint()) == AcousticVisibility.Visibility.CLEAR
            && AcousticVisibility.test(entry.scene(), path.points().get(path.points().size() - 2), listener)
                == AcousticVisibility.Visibility.CLEAR;
    }

    private void advanceCapture() {
        long started = System.nanoTime();
        int cellsBefore = capture.capturedCells();
        long captureStarted = ClientDiagnostics.start();
        boolean complete;
        try {
            complete = capture.capture(level, new WorkSlice(settings.captureCellsPerTick(),
                ClientPerformancePolicy.DEFAULT.voiceCaptureNanos(), System::nanoTime));
            captureNanos = System.nanoTime() - started;
        } finally {
            ClientDiagnostics.finish(DiagnosticStage.VOICE_CAPTURE, captureStarted,
                capture.capturedCells() - cellsBefore);
        }
        if (!complete) return;
        var previous = cache.get(capturingSpeaker);
        VoiceGeometrySnapshot snapshot;
        long finalizeStarted = ClientDiagnostics.start();
        try {
            snapshot = capture.finish(revision);
        } finally {
            ClientDiagnostics.finish(DiagnosticStage.VOICE_FINALIZE, finalizeStarted, capture.capturedCells());
        }
        captureNanos = System.nanoTime() - started;
        submit(capturingSpeaker, capturedSource, capturedListener, snapshot, previous == null ? null : previous.result().path(),
            captureStartedNanos, captureStartedNanos);
        discardCapture();
    }

    Future<?> submit(UUID speaker, Vec3 source, Vec3 listener, VoiceGeometrySnapshot geometry, VoicePath previous,
            long endpointsObservedNanos, long geometryCapturedNanos) {
        var request = new Request(speaker, generation, leases.get(speaker), revision, source, listener, geometry, profile,
            endpointsObservedNanos, geometryCapturedNanos);
        return submit(new Search(request, new VoicePathSolver.Cursor(geometry, source, listener, previous,
            settings.routeHysteresis(), profile)));
    }

    private Future<?> submit(Search search) {
        var request = search.request();
        pendingRequest = request;
        long submitted = System.nanoTime();
        int maximumNodes = settings.maximumExpandedNodes();
        pending = worker.submit(() -> {
            long started = System.nanoTime();
            VoiceTelemetry.record(VoiceTelemetry.Interval.SOLVE_QUEUE, started - submitted);
            try {
                var step = search.cursor().advance(maximumNodes, CURSOR_ENTRIES);
                return new Completed(search, step, System.nanoTime());
            } finally { VoiceTelemetry.record(VoiceTelemetry.Interval.SOLVE_EXECUTION, System.nanoTime() - started); }
        });
        return pending;
    }

    void acceptCompleted() {
        if (pending == null || !pending.isDone()) return;
        try {
            var completed = pending.get();
            var request = completed.search().request();
            VoiceTelemetry.record(VoiceTelemetry.Interval.SOLVE_APPLY, System.nanoTime() - completed.finishedNanos());
            if (request.generation() == generation && request.profile() == profile && owns(request)) {
                acceptSearch(completed);
            } else VoiceTelemetry.count(request.generation() != generation ? VoiceTelemetry.Decision.SOLVE_STALE_GENERATION
                : currentSpeakers.contains(request.speaker()) ? VoiceTelemetry.Decision.SOLVE_STALE_GEOMETRY
                : VoiceTelemetry.Decision.SOLVE_ABSENT_SPEAKER, false);
        } catch (InterruptedException exception) {
            Thread.currentThread().interrupt();
        } catch (java.util.concurrent.ExecutionException exception) {
            VoiceTelemetry.count(VoiceTelemetry.Decision.SOLVE_FAILED, false);
            ClientDiagnostics.error(DiagnosticFailurePoint.VOICE_SOLVER, exception.getCause());
            if (pendingRequest != null && pendingRequest.generation() == generation && owns(pendingRequest)) {
                cache.remove(pendingRequest.speaker());
                invalidation.remove(pendingRequest.speaker());
                diagnostics.remove(pendingRequest.speaker());
            }
            long now = System.nanoTime();
            if (now - lastSolverFailureLog > 30_000_000_000L) {
                System.getLogger(VoiceRenderCoordinator.class.getName()).log(System.Logger.Level.WARNING,
                    "Spatial voice calculation failed; using ordinary voice playback", exception.getCause());
                lastSolverFailureLog = now;
            }
        } catch (java.util.concurrent.CancellationException ignored) {
            VoiceTelemetry.count(VoiceTelemetry.Decision.SOLVE_CANCELLED, false);
            // World and device resets cancel detached work.
        }
        pending = null;
        pendingRequest = null;
    }

    private void acceptSearch(Completed completed) {
        var request = completed.search().request();
        var step = completed.step();
        UUID speaker = request.speaker();
        switch (step.progress()) {
            case COMPLETE -> {
                cache.put(speaker, new VoicePathCache.Entry(generation, request.revision(), request.source(), request.listener(),
                    request.geometry(), step.result(), request.geometryCapturedNanos(), request.endpointsObservedNanos()));
                VoiceTelemetry.count(VoiceTelemetry.Decision.SOLVE_ACCEPTED, false);
                paddingBySpeaker.remove(speaker);
                invalidation.remove(speaker);
            }
            case YIELDED -> yielded.put(speaker, completed.search());
            case WAITING_FOR_GEOMETRY -> {
                int padding = paddingBySpeaker.getOrDefault(speaker, settings.capturePadding());
                int maximumPadding = Math.max(settings.capturePadding(), settings.maximumSpan() / 2);
                if (step.result().boundaryReached() && padding < maximumPadding) {
                    paddingBySpeaker.put(speaker, Math.min(maximumPadding, padding + Math.max(2, settings.capturePadding())));
                } else {
                    waiting.put(speaker, new Wait(request));
                }
            }
            case RESOURCE_LIMIT -> waiting.put(speaker, new Wait(request));
            case CANCELLED -> VoiceTelemetry.count(VoiceTelemetry.Decision.SOLVE_CANCELLED, false);
        }
        if (settings.debug()) diagnostics.put(speaker, new Diagnostic(step.result().status(), step.result().path(),
            request.revision(), step.result().expandedNodes(), step.result().solveNanos(), 0, 0, step.progress().name()));
    }

    private boolean nearby(Vec3 originalSource, Vec3 originalListener, Vec3 source, Vec3 listener) {
        double square = settings.movementThreshold() * settings.movementThreshold();
        return originalSource.distanceToSqr(source) < square && originalListener.distanceToSqr(listener) < square;
    }

    private boolean owns(Request request) {
        return Objects.equals(leases.get(request.speaker()), request.lease());
    }

    public void geometryChanged(ClientLevel world, BlockPos position) {
        if (world == level) geometryChanged(position);
    }

    void geometryChanged(BlockPos position) {
        if (dirtyGeometry.blockChanged(generation, position, cells -> fenceAffected(
                scene -> cells.stream().anyMatch(scene::contains),
                current -> cells.stream().anyMatch(current::contains),
                wait -> cells.stream().anyMatch(wait::contains),
                id -> cells.stream().anyMatch(cell -> visibility.contains(id, cell))))) {
            fence(currentSpeakers);
        }
    }

    public void chunksChanged(ClientLevel world, int x, int z) {
        if (world != level) return;
        if (dirtyGeometry.chunkChanged(generation, x, z, () -> fenceAffected(
                scene -> scene.overlapsChunk(x, z),
                current -> current.overlapsChunk(x, z),
                wait -> wait.overlapsChunk(x, z),
                id -> visibility.overlapsChunk(id, x, z)))) {
            fence(currentSpeakers);
        }
    }

    private void fenceAffected(Predicate<VoiceGeometrySnapshot> sceneAffected,
            Predicate<VoiceSceneCapture> captureAffected, Predicate<Wait> waitAffected, Predicate<UUID> visibilityAffected) {
        Set<UUID> affected = new HashSet<>();
        if (capture != null && captureAffected.test(capture)) affected.add(capturingSpeaker);
        if (pendingRequest != null && owns(pendingRequest) && sceneAffected.test(pendingRequest.geometry())) {
            affected.add(pendingRequest.speaker());
        }
        for (UUID id : currentSpeakers) {
            var entry = cache.get(id);
            var search = yielded.get(id);
            var wait = waiting.get(id);
            if ((entry != null && sceneAffected.test(entry.scene())) || (search != null && sceneAffected.test(search.request().geometry()))
                    || (wait != null && waitAffected.test(wait)) || visibilityAffected.test(id)) affected.add(id);
        }
        fence(affected);
    }

    private void fence(Set<UUID> affected) {
        if (affected.isEmpty()) return;

        revision++;
        for (UUID id : affected) {
            if (fenced.add(id)) leases.computeIfPresent(id, (ignored, lease) -> ++nextLease);
            acceptedPresentation.remove(id);
            diagnostics.remove(id);
            cache.remove(id);
            yielded.remove(id);
            waiting.remove(id);
            visibility.invalidate(id);
            invalidation.put(id, "geometry");
        }
        if (capture != null && affected.contains(capturingSpeaker)) discardCapture();
        state.publish(acceptedPresentation);
    }

    private void discardCapture() {
        capture = null;
        capturingSpeaker = null;
    }

    public Map<UUID, Diagnostic> diagnostics() { return Map.copyOf(diagnostics); }
    public long captureNanos() { return captureNanos; }
    public long cacheHits() { return cacheHits; }
    public long cacheMisses() { return cacheMisses; }

    public void reset() {
        generation++;
        revision++;
        if (pending != null) {
            if (pending.cancel(true)) VoiceTelemetry.count(VoiceTelemetry.Decision.SOLVE_CANCELLED, false);
            else acceptCompleted();
        }
        pending = null;
        pendingRequest = null;
        discardCapture();
        cache.clear();
        sharedGeometry.clear();
        diagnostics.clear();
        invalidation.clear();
        lastScheduled.clear();
        paddingBySpeaker.clear();
        yielded.clear();
        waiting.clear();
        acceptedPresentation.clear();
        visibility.clear();
        dirtyGeometry.reset(generation);
        leases.clear();
        fenced.clear();
        state.clear();
        level = null;
        currentSpeakers = Set.of();
    }

    @Override public void close() { reset(); worker.shutdownNow(); }
}
