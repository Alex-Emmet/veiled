package net.methanium.veiled.client.voice;

import de.maxhenkel.voicechat.voice.client.ClientManager;
import java.util.HashMap;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import net.methanium.veiled.client.diagnostics.ClientDiagnostics;
import net.methanium.veiled.client.performance.ClientPerformancePolicy;
import net.methanium.veiled.client.performance.WorkSlice;
import net.methanium.veiled.client.voice.geometry.*;
import net.methanium.veiled.debug.client.DiagnosticFailurePoint;
import net.methanium.veiled.debug.client.DiagnosticStage;
import net.methanium.veiled.infrastructure.voice.VoiceTelemetry;
import net.minecraft.client.Minecraft;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.core.BlockPos;
import net.minecraft.world.phys.Vec3;
import net.minecraft.world.level.ClipContext;
import net.minecraft.world.phys.HitResult;
import net.minecraft.world.phys.shapes.CollisionContext;

public final class VoiceRenderCoordinator implements AutoCloseable {
    public record Diagnostic(VoicePathSolver.Status status, VoicePath path, long revision,
                             int expandedNodes, long solveNanos, double speakerAlignment,
                             double listenerAlignment, String cache) {}
    private record Request(UUID speaker, long generation, long revision, Vec3 source, Vec3 listener,
                           VoiceGeometrySnapshot geometry, VoicePath previous, net.methanium.veiled.infrastructure.acoustic.runtime.AcousticListeningProfile profile, long endpointsObservedNanos,
                           long geometryCapturedNanos) {}
    private record Completed(Request request, VoicePathSolver.Result result, long finishedNanos) {}
    private static final class VisibilityCheck {
        final Vec3 source, listener;
        final int steps;
        int next;
        VisibilityCheck(Vec3 source, Vec3 listener, int steps) {
            this.source = source; this.listener = listener; this.steps = steps;
        }
    }
    private final VoiceSpatialState state;
    private final VoiceSpatialSettings settings;
    private final VoicePathCache cache = new VoicePathCache();
    private final VoiceGeometryCache sharedGeometry = new VoiceGeometryCache(262144);
    private final ExecutorService worker = Executors.newSingleThreadExecutor(
        Thread.ofVirtual().name("veiled-voice-acoustics-", 0).factory());
    private final Map<UUID, Diagnostic> diagnostics = new HashMap<>();
    private final Map<UUID, String> invalidation = new HashMap<>();
    private final Map<UUID, Long> lastScheduled = new HashMap<>();
    private final Map<UUID, Integer> paddingBySpeaker = new HashMap<>();
    private Set<UUID> currentSpeakers = Set.of();
    private final Map<UUID, VoiceRenderParameters> acceptedPresentation = new HashMap<>();
    private final Map<UUID, VisibilityCheck> visibilityChecks = new HashMap<>();
    private UUID visibilityNext;
    private ClientLevel level;
    private net.methanium.veiled.infrastructure.acoustic.runtime.AcousticListeningProfile profile = net.methanium.veiled.infrastructure.acoustic.runtime.AcousticListeningProfile.PARTICIPANT;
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
        this.state = state;
        this.settings = settings;
    }

    public void tick(Minecraft client, Set<UUID> speakers, boolean enabled) {
        var requested = net.methanium.veiled.infrastructure.voice.ClientVoiceListeningState.profile();
        var currentProfile = requested == null ? net.methanium.veiled.infrastructure.acoustic.runtime.AcousticListeningProfile.PARTICIPANT : requested;
        if (profile != currentProfile) { reset(); profile = currentProfile; }
        if (level != client.level) {
            reset();
            level = client.level;
        }
        if (level == null || client.player == null || !enabled) {
            if (pending != null || capture != null || !diagnostics.isEmpty() || !acceptedPresentation.isEmpty()
                    || !visibilityChecks.isEmpty()) reset();
            state.clear();
            return;
        }
        speakers = Set.copyOf(speakers);
        currentSpeakers = speakers;
        // Use exactly SVC's camera transform, including spectator and free-camera policy.
        var camera = ClientManager.getCameraState();
        Vec3 listener = camera.position();
        var forward = camera.forward();
        Vec3 listenerForward = new Vec3(forward.x(), forward.y(), forward.z());
        long endpointsObserved = System.nanoTime();
        acceptCompleted(speakers);
        cache.retain(speakers);
        diagnostics.keySet().retainAll(speakers);
        invalidation.keySet().retainAll(speakers);
        lastScheduled.keySet().retainAll(speakers);
        paddingBySpeaker.keySet().retainAll(speakers);
        acceptedPresentation.keySet().retainAll(speakers);
        visibilityChecks.keySet().retainAll(speakers);
        acceptedPresentation.keySet().removeIf(id -> invalidation.containsKey(id) && !invalidation.get(id).equals("movement"));
        var published = new HashMap<>(acceptedPresentation);
        var needingWork = new HashMap<UUID, Vec3>();
        var ordered = new java.util.ArrayList<>(speakers);
        ordered.sort(java.util.Comparator.naturalOrder());
        int start = visibilityNext == null ? 0 : java.util.Collections.binarySearch(ordered, visibilityNext);
        if (start < 0) start = -start - 1;
        if (start == ordered.size()) start = 0;
        var policy = ClientPerformancePolicy.DEFAULT;
        var visibilitySlice = new WorkSlice(policy.voiceVisibilityCells(), policy.voiceVisibilityNanos(), System::nanoTime);
        visibilityNext = null;
        for (int i = 0; i < ordered.size(); i++) {
            UUID id = ordered.get((start + i) % ordered.size());
            var speaker = level.getPlayerByUUID(id);
            if (speaker == null || speaker == client.player) { published.remove(id); continue; }
            Vec3 source = speaker.getEyePosition();
            Boolean visible = profile.transmitsThroughPortalPanels() ? Boolean.FALSE : directlyVisible(id, source, listener, visibilitySlice);
            if (visible == null) { visibilityNext = id; break; }
            published.remove(id);
            if (visible) {
                double length = source.distanceTo(listener);
                double directional = VoiceDirectionality.combinedGain(source, speaker.getLookAngle(), listener,
                    listenerForward, listener, source, settings.direction());
                published.put(id, new VoiceRenderParameters(source, length, 1, directional, revision, 0, "direct", endpointsObserved, endpointsObserved));
                continue;
            }
            var entry = cache.get(id);
            int padding = paddingBySpeaker.getOrDefault(id, settings.capturePadding());
            boolean expandBoundary = entry != null && entry.result().boundaryReached()
                && padding < Math.max(settings.capturePadding(), settings.maximumSpan() / 2);
            boolean valid = entry != null && entry.matches(generation, source, listener, settings.movementThreshold())
                && !invalidation.containsKey(id) && !expandBoundary && endpointsClear(entry, source, listener, profile);
            if (!valid) needingWork.put(id, source);
            else cacheHits++;
            if (!valid && profile.transmitsThroughPortalPanels()) continue;
            // Keep the accepted source stationary while a replacement is calculated.
            // The audio adapter fades between accepted topologies instead of panning through a wall.
            if (entry == null || entry.worldGeneration() != generation
                    || invalidation.containsKey(id) && !invalidation.get(id).equals("movement")) continue;
            var path = entry.result().path();
            if (path == null && entry.result().status() == VoicePathSolver.Status.INCOMPLETE) continue;
            Vec3 apparent = path == null || path.direct() ? source : path.apparentSource();
            Vec3 first = path == null || path.direct() ? listener : path.firstWaypoint();
            double length = path == null || path.direct() ? source.distanceTo(listener)
                : path.pathLength() - entry.speaker().distanceTo(first) - entry.listener().distanceTo(path.points().get(path.points().size() - 2))
                    + source.distanceTo(first) + listener.distanceTo(path.points().get(path.points().size() - 2));
            double directional = VoiceDirectionality.combinedGain(source, speaker.getLookAngle(), listener,
                listenerForward, first, apparent, settings.direction());
            published.put(id, new VoiceRenderParameters(apparent, Math.max(0, length),
                path == null ? settings.obstructedGain() : path.transmissionGain(), directional,
                entry.geometryRevision(), path == null ? -1 : path.routeId(), path == null ? "incomplete" : path.routeKey(),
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
        UUID nextSpeaker = leastRecentlyScheduled(needingWork.keySet(), lastScheduled);
        Vec3 nextSource = nextSpeaker == null ? null : needingWork.get(nextSpeaker);
        if (capture == null && pending == null && nextSpeaker != null) {
            var previous = cache.get(nextSpeaker);
            if (previous != null && !previous.result().boundaryReached() && !invalidation.containsKey(nextSpeaker)
                    && interior(previous.scene(), nextSource) && interior(previous.scene(), listener)) {
                submit(new Request(nextSpeaker, generation, revision, nextSource, listener,
                    previous.scene(), previous.result().path(), profile, endpointsObserved, previous.geometryCapturedNanos()));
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
        if (capture != null) advanceCapture(speakers);
    }

    static UUID leastRecentlyScheduled(Set<UUID> candidates, Map<UUID, Long> scheduled) {
        return candidates.stream().min(java.util.Comparator
            .comparingLong((UUID id) -> scheduled.getOrDefault(id, Long.MIN_VALUE))
            .thenComparing(UUID::toString)).orElse(null);
    }

    private Boolean directlyVisible(UUID speaker, Vec3 source, Vec3 listener, WorkSlice slice) {
        int steps = Math.max(1, (int) Math.ceil(source.distanceTo(listener) * 2));
        if (steps > 4096) { visibilityChecks.remove(speaker); return false; }
        var check = visibilityChecks.get(speaker);
        if (check == null || !check.source.equals(source) || !check.listener.equals(listener)) {
            check = new VisibilityCheck(source, listener, steps);
            visibilityChecks.put(speaker, check);
        }
        while (check.next < steps) {
            if (!slice.tryAcquire()) return null;
            Vec3 from = source.lerp(listener, (double) check.next / steps);
            Vec3 to = source.lerp(listener, (double) (check.next + 1) / steps);
            var first = BlockPos.containing(from);
            var last = BlockPos.containing(to);
            if (level.isOutsideBuildHeight(first) || level.isOutsideBuildHeight(last)
                    || !level.hasChunk(first.getX() >> 4, first.getZ() >> 4)
                    || !level.hasChunk(last.getX() >> 4, last.getZ() >> 4)
                    || level.clip(new ClipContext(from, to, ClipContext.Block.COLLIDER,
                        ClipContext.Fluid.NONE, CollisionContext.empty())).getType() != HitResult.Type.MISS) {
                visibilityChecks.remove(speaker);
                return false;
            }
            check.next++;
        }
        visibilityChecks.remove(speaker);
        return true;
    }

    private static boolean interior(VoiceGeometrySnapshot scene, Vec3 position) {
        var pos = BlockPos.containing(position);
        return scene.contains(pos.offset(-2, -2, -2)) && scene.contains(pos.offset(2, 2, 2));
    }

    private static boolean endpointsClear(VoicePathCache.Entry entry, Vec3 source, Vec3 listener,
            net.methanium.veiled.infrastructure.acoustic.runtime.AcousticListeningProfile profile) {
        if (entry.speaker().equals(source) && entry.listener().equals(listener)) return true;
        if (profile.transmitsThroughPortalPanels()) return false;
        var path = entry.result().path();
        if (path == null) return true;
        if (path.direct()) return AcousticVisibility.test(entry.scene(), source, listener) == AcousticVisibility.Visibility.CLEAR;
        return AcousticVisibility.test(entry.scene(), source, path.firstWaypoint()) == AcousticVisibility.Visibility.CLEAR
            && AcousticVisibility.test(entry.scene(), path.points().get(path.points().size() - 2), listener)
                == AcousticVisibility.Visibility.CLEAR;
    }

    private void advanceCapture(Set<UUID> speakers) {
        if (!speakers.contains(capturingSpeaker) || capture.dirty()) {
            capture = null;
            return;
        }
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
        var request = new Request(capturingSpeaker, generation, revision, capturedSource, capturedListener,
            snapshot, previous == null ? null : previous.result().path(), profile, captureStartedNanos, captureStartedNanos);
        captureNanos = System.nanoTime() - started;
        capture = null;
        submit(request);
    }

    private void submit(Request request) {
        pendingRequest = request;
        long submitted = System.nanoTime();
        int maximumNodes = settings.maximumExpandedNodes();
        double hysteresis = settings.routeHysteresis();
        pending = worker.submit(() -> {
            long started = System.nanoTime();
            VoiceTelemetry.record(VoiceTelemetry.Interval.SOLVE_QUEUE, started - submitted);
            try {
                var result = new VoicePathSolver().solve(request.geometry(), request.source(), request.listener(),
                    maximumNodes, request.previous(), hysteresis, request.profile());
                return new Completed(request, result, System.nanoTime());
            } finally { VoiceTelemetry.record(VoiceTelemetry.Interval.SOLVE_EXECUTION, System.nanoTime() - started); }
        });
    }

    private void acceptCompleted(Set<UUID> speakers) {
        if (pending == null || !pending.isDone()) return;
        try {
            var completed = pending.get();
            var request = completed.request();
            VoiceTelemetry.record(VoiceTelemetry.Interval.SOLVE_APPLY, System.nanoTime() - completed.finishedNanos());
            if (request.generation() == generation && request.revision() == revision && request.profile() == profile && speakers.contains(request.speaker())) {
                cache.put(request.speaker(), new VoicePathCache.Entry(generation, revision, request.source(), request.listener(),
                    request.geometry(), completed.result(), request.geometryCapturedNanos(), request.endpointsObservedNanos()));
                VoiceTelemetry.count(VoiceTelemetry.Decision.SOLVE_ACCEPTED, false);
                if (completed.result().boundaryReached()) {
                    int currentPadding = paddingBySpeaker.getOrDefault(request.speaker(), settings.capturePadding());
                    int maximumPadding = Math.max(settings.capturePadding(), settings.maximumSpan() / 2);
                    paddingBySpeaker.put(request.speaker(), Math.min(maximumPadding,
                        currentPadding + Math.max(2, settings.capturePadding())));
                } else {
                    paddingBySpeaker.remove(request.speaker());
                }
                invalidation.remove(request.speaker());
                if (settings.debug()) diagnostics.put(request.speaker(), new Diagnostic(completed.result().status(),
                    completed.result().path(), revision, completed.result().expandedNodes(), completed.result().solveNanos(), 0, 0, "miss"));
            } else VoiceTelemetry.count(request.generation() != generation ? VoiceTelemetry.Decision.SOLVE_STALE_GENERATION
                : request.revision() != revision ? VoiceTelemetry.Decision.SOLVE_STALE_GEOMETRY
                : VoiceTelemetry.Decision.SOLVE_ABSENT_SPEAKER, false);
        } catch (InterruptedException exception) {
            Thread.currentThread().interrupt();
        } catch (java.util.concurrent.ExecutionException exception) {
            VoiceTelemetry.count(VoiceTelemetry.Decision.SOLVE_FAILED, false);
            ClientDiagnostics.error(DiagnosticFailurePoint.VOICE_SOLVER, exception.getCause());
            if (pendingRequest != null) {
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

    public void geometryChanged(BlockPos position) {
        state.clear();
        visibilityChecks.clear();
        acceptedPresentation.clear();
        sharedGeometry.remove(position);
        if (capture != null) capture.changed(position);
        boolean relevant = capture != null && capture.contains(position);
        for (UUID id : currentSpeakers) {
            var entry = cache.get(id);
            if (entry != null && entry.scene().contains(position)) {
                invalidation.put(id, "geometry");
                relevant = true;
            }
        }
        if (relevant || pendingRequest != null && pendingRequest.geometry().contains(position)) revision++;
    }

    public void chunksChanged(int x, int z) {
        state.clear();
        visibilityChecks.clear();
        acceptedPresentation.clear();
        long started = ClientDiagnostics.start();
        long invalidatedCells = 0;
        try {
            invalidatedCells = sharedGeometry.invalidateChunk(x, z);
            boolean relevant = pendingRequest != null && pendingRequest.geometry().overlapsChunk(x, z);
            for (UUID id : currentSpeakers) {
                var entry = cache.get(id);
                if (entry != null && entry.scene().overlapsChunk(x, z)) {
                    invalidation.put(id, "chunk " + x + "," + z);
                    relevant = true;
                }
            }
            if (capture != null && capture.overlapsChunk(x, z)) {
                capture = null;
                relevant = true;
            }
            if (relevant) revision++;
        } finally {
            ClientDiagnostics.finish(DiagnosticStage.VOICE_CHUNK_INVALIDATION, started, invalidatedCells);
        }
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
            else acceptCompleted(Set.of());
        }
        pending = null;
        pendingRequest = null;
        capture = null;
        cache.clear();
        sharedGeometry.clear();
        diagnostics.clear();
        invalidation.clear();
        lastScheduled.clear();
        paddingBySpeaker.clear();
        acceptedPresentation.clear();
        visibilityChecks.clear();
        visibilityNext = null;
        state.clear();
        level = null;
        currentSpeakers = Set.of();
    }

    @Override public void close() { reset(); worker.shutdownNow(); }
}
