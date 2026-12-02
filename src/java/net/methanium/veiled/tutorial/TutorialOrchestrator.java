package net.methanium.veiled.tutorial;

import java.nio.file.Path;
import java.util.Collection;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.function.Predicate;
import net.fabricmc.fabric.api.networking.v1.ServerPlayNetworking;
import net.methanium.veiled.Veiled;
import net.methanium.veiled.infrastructure.voice.SpatialVoiceSnapshot;
import net.methanium.veiled.infrastructure.world.WorldHost;
import net.methanium.veiled.network.payload.spatial.LobbyTutorialActionPayload;
import net.methanium.veiled.network.payload.spatial.LobbyTutorialActionPayload.Action;
import net.methanium.veiled.network.payload.spatial.LobbyTutorialStatusPayload;
import net.methanium.veiled.network.payload.spatial.LobbyTutorialStatusPayload.Status;
import net.methanium.veiled.server.lifecycle.DrainOutcome;
import net.methanium.veiled.server.lifecycle.ShutdownDeadline;
import net.methanium.veiled.server.lobby.PublicLobbyCoordinator;
import net.methanium.veiled.server.lobby.PublicLobbyRuntime;
import net.methanium.veiled.server.runtime.VeiledOperationException;
import net.methanium.veiled.server.spatial.PlayerSpatialContexts;
import net.methanium.veiled.server.spatial.VoiceRoutingRegistry;
import net.methanium.veiled.spatial.GuidanceTarget;
import net.methanium.veiled.spatial.SpatialContextId;
import net.methanium.veiled.spatial.SpatialContextKind;
import net.methanium.veiled.tutorial.TutorialProgressRepository.SaveOutcome;
import net.methanium.veiled.tutorial.TutorialProgressRepository.Snapshot;
import net.minecraft.network.chat.Component;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerPlayer;

public final class TutorialOrchestrator {
    public enum Admission { ALLOWED, ACTIVE, UNSUPPORTED_ACTIVE, PENDING, INVALID, UNAVAILABLE }

    private record Attachment(PublicLobbyRuntime lobby, SpatialContextId context, long sequence, long voiceEpoch) {}

    private static final class Operation {
        final ServerPlayer player;
        final Attachment attachment;
        final TutorialLessonRegistry.Lesson lesson;
        final TutorialLessonRegistry.Step step;
        final TutorialLessonRegistry.Region region;
        boolean active;
        boolean inside;
        boolean firstObservation;
        GuidanceTarget guidance;

        Operation(ServerPlayer player, Attachment attachment, TutorialLessonRegistry.Lesson lesson,
                TutorialLessonRegistry.Step step) {
            this.player = player;
            this.attachment = attachment;
            this.lesson = lesson;
            this.step = step;
            region = TutorialLessonRegistry.region(attachment.lobby().release().definition(), step.requirement());
        }

        boolean inside() { return region.contains(player.getX(), player.getY(), player.getZ()); }
    }

    private final MinecraftServer server;
    private final PublicLobbyCoordinator lobby;
    private final PlayerSpatialContexts contexts;
    private final Predicate<UUID> mayStart;
    private final TutorialProgressRepository progress;
    private final Map<UUID, Operation> operations = new HashMap<>();
    private final Map<ServerPlayer, LobbyTutorialStatusPayload> delivered = new java.util.IdentityHashMap<>();
    private Set<UUID> requested = Set.of();
    private boolean stopping;

    public TutorialOrchestrator(MinecraftServer server, WorldHost worlds, PublicLobbyCoordinator lobby,
            PlayerSpatialContexts contexts, Path directory, Predicate<UUID> mayStart, Runnable eligibilityChanged) {
        this.server = server;
        this.lobby = lobby;
        this.contexts = contexts;
        this.mayStart = mayStart;
        progress = new TutorialProgressRepository(new TutorialProgressStore(directory), worlds::submitArtifactJob,
            eligibilityChanged, System::nanoTime);
    }

    public void retainRequested(Collection<UUID> players) {
        requireServerThread();
        if (!lobby.enabled() || stopping) return;
        requested = Set.copyOf(players);
        requested.forEach(progress::ensureLoaded);
    }

    public void connected(UUID player) {
        requireServerThread();
        if (lobby.enabled()) progress.ensureLoaded(player);
    }

    public boolean blocksAdmission(UUID id) { return admission(id) != Admission.ALLOWED; }

    public Admission admission(UUID id) {
        if (!lobby.enabled()) return Admission.ALLOWED;
        return switch (progress.state(id)) {
            case READY -> {
                var saved = progress.snapshot(id).progress();
                if (saved == null || !saved.disposition().blocksAdmission()) yield Admission.ALLOWED;
                yield TutorialLessonRegistry.resolve(saved.tutorialId(), saved.contentVersion()) == null
                    ? Admission.UNSUPPORTED_ACTIVE : Admission.ACTIVE;
            }
            case INVALID -> Admission.INVALID;
            case UNAVAILABLE -> Admission.UNAVAILABLE;
            case UNLOADED, QUEUED, LOADING, RETRY_WAIT, WRITING -> Admission.PENDING;
        };
    }

    public String admissionIssue(UUID id) {
        return switch (admission(id)) {
            case PENDING -> "room.tutorial.pending";
            case INVALID -> "room.tutorial.invalid";
            case UNAVAILABLE -> "room.tutorial.unavailable";
            case ALLOWED, ACTIVE, UNSUPPORTED_ACTIVE -> null;
        };
    }

    public void retryProgress(UUID id) {
        requireServerThread();
        if (!lobby.enabled() || stopping) throw unavailable("unavailable");
        progress.retryLoad(id);
    }

    public CompletableFuture<Boolean> resetProgress(UUID id, boolean skipped) {
        requireServerThread();
        if (!lobby.enabled() || stopping) throw unavailable("unavailable");
        var lesson = TutorialLessonRegistry.INTRODUCTION;
        var disposition = skipped ? TutorialProgress.Disposition.SKIPPED : TutorialProgress.Disposition.PAUSED;
        var candidate = new TutorialProgress(id, lesson.id(), lesson.version(), disposition, Set.of(), lesson.steps().getFirst().id());
        return progress.reset(candidate);
    }

    public void run(ServerPlayer player, Action action) {
        requireServerThread();
        Attachment attachment = attach(player);
        if (attachment == null) throw unavailable("unavailable");
        UUID id = player.getUUID();
        var snapshot = progress.snapshot(id);
        if (snapshot == null) throw unavailable(switch (progress.state(id)) {
            case WRITING -> "writing";
            case RETRY_WAIT -> "retry_wait";
            case INVALID -> "invalid_checkpoint";
            case UNAVAILABLE -> "storage_unavailable";
            default -> "loading";
        });
        var saved = snapshot.progress();
        switch (action) {
            case START -> {
                if (saved != null && saved.disposition().blocksAdmission()) throw unavailable("use_resume");
                var lesson = TutorialLessonRegistry.INTRODUCTION;
                begin(player, attachment, snapshot, lesson, lesson.steps().getFirst(), Set.of());
            }
            case RESUME -> {
                if (saved == null || !saved.disposition().blocksAdmission()) throw unavailable("no_checkpoint");
                var lesson = TutorialLessonRegistry.resolve(saved.tutorialId(), saved.contentVersion());
                var step = lesson == null ? null : lesson.resume(saved);
                if (step == null) throw unavailable("unsupported");
                begin(player, attachment, snapshot, lesson, step, saved.completedSteps());
            }
            case PAUSE, SKIP -> {
                if (saved == null || !saved.disposition().blocksAdmission()) throw unavailable("no_checkpoint");
                var target = action == Action.PAUSE ? TutorialProgress.Disposition.PAUSED : TutorialProgress.Disposition.SKIPPED;
                var operation = operations.get(id);
                if (operation != null) operation.active = false;
                progress.save(snapshot, new TutorialProgress(id, saved.tutorialId(), saved.contentVersion(), target,
                    saved.completedSteps(), saved.checkpointId()), outcome -> {
                    if (outcome == SaveOutcome.COMMITTED || outcome == SaveOutcome.UNRESOLVED) retire(operation);
                    else if (operation != null && current(operation)) operation.active = true;
                    if (attachment.equals(attach(player))) tell(player, switch (outcome) {
                        case COMMITTED -> target.name().toLowerCase(java.util.Locale.ROOT);
                        case UNRESOLVED -> "storage_unavailable";
                        default -> "save_failed";
                    });
                });
            }
            case REPLAY -> {
                var operation = operations.get(id);
                if (operation == null || !operation.active || !current(operation)) throw unavailable("use_resume");
                present(operation);
            }
        }
    }

    public void request(ServerPlayer player, LobbyTutorialActionPayload request,
            java.util.function.BooleanSupplier feedbackAllowed) {
        requireServerThread();
        boolean replayFeedback = false;
        try {
            if (!contexts.matches(player, new SpatialContextId(request.contextId()), request.sequence())) throw unavailable("stale");
            if (request.action() == Action.REPLAY) {
                if (!feedbackAllowed.getAsBoolean()) return;
                replayFeedback = true;
            }
            run(player, request.action());
        } catch (VeiledOperationException failure) {
            if (replayFeedback || feedbackAllowed.getAsBoolean()) failure.messages().forEach(player::sendSystemMessage);
        }
    }

    private Attachment attach(ServerPlayer player) {
        return attach(player, VoiceRoutingRegistry.forServer(server).snapshot());
    }

    private Attachment attach(ServerPlayer player, SpatialVoiceSnapshot routing) {
        if (stopping || server.getPlayerList().getPlayer(player.getUUID()) != player || !mayStart.test(player.getUUID())) return null;
        var scene = lobby.readyLobby().orElse(null);
        if (scene == null || !scene.contains(player)) return null;
        var attachment = contexts.current(player);
        var view = attachment.context().orElse(null);
        if (view == null || view.kind() != SpatialContextKind.PUBLIC_LOBBY
                || !view.id().equals(scene.prepared().acoustics().contextId())) return null;
        var voice = routing.endpoint(player);
        if (voice == null || !voice.mayTransmit() || !view.id().equals(voice.contextId())) return null;
        return new Attachment(scene, view.id(), attachment.contextSequence(), voice.epoch());
    }

    private boolean current(Operation operation) {
        return operations.get(operation.player.getUUID()) == operation && operation.attachment.equals(attach(operation.player));
    }

    private void begin(ServerPlayer player, Attachment attachment, Snapshot prior, TutorialLessonRegistry.Lesson lesson,
            TutorialLessonRegistry.Step step, Set<String> completed) {
        var operation = new Operation(player, attachment, lesson, step);
        UUID id = player.getUUID();
        retire(operations.get(id));
        operations.put(id, operation);
        var next = new TutorialProgress(id, lesson.id(), lesson.version(), TutorialProgress.Disposition.IN_PROGRESS, completed, step.id());
        progress.save(prior, next, outcome -> {
            if (!current(operation)) {
                retire(operation);
                return;
            }
            if (outcome != SaveOutcome.COMMITTED) {
                retire(operation);
                tell(player, outcome == SaveOutcome.UNRESOLVED ? "storage_unavailable" : "save_failed");
                return;
            }
            operation.active = true;
            operation.inside = operation.inside();
            operation.firstObservation = true;
        });
    }

    public void tick() {
        progress.tick(id -> requested.contains(id) || operations.containsKey(id)
            || server.getPlayerList().getPlayer(id) != null);
        if (stopping || !lobby.enabled()) return;
        for (var operation : List.copyOf(operations.values())) {
            if (!current(operation)) {
                retire(operation);
                continue;
            }
            if (!operation.active) continue;
            boolean inside = operation.inside();
            var requirement = operation.step.requirement();
            boolean first = operation.firstObservation;
            boolean entered = requirement.satisfied(operation.inside, inside, first);
            operation.firstObservation = false;
            operation.inside = inside;
            if (entered && requirement.accepts(new TutorialLessonRegistry.EnteredRegion(operation.region.id()))) {
                advance(operation);
            } else if (first) {
                present(operation);
            }
        }
        var ready = lobby.readyLobby().orElse(null);
        if (ready == null) {
            delivered.clear();
            return;
        }
        delivered.keySet().removeIf(player -> !ready.contains(player));
        var routing = VoiceRoutingRegistry.forServer(server).snapshot();
        for (var player : ready.occupants()) publish(player, ready, routing);
    }

    private void publish(ServerPlayer player, PublicLobbyRuntime ready, SpatialVoiceSnapshot routing) {
        if (!ready.contains(player) || !ServerPlayNetworking.canSend(player, LobbyTutorialStatusPayload.TYPE)) return;
        var contextId = ready.prepared().acoustics().contextId();
        var sequence = contexts.current(player).contextSequence();
        if (!contexts.canPublishDependents(player, contextId, sequence)) return;
        var status = attach(player, routing) == null ? Status.UNAVAILABLE : status(player.getUUID());
        var projection = new LobbyTutorialStatusPayload(contextId.value(), sequence, status);
        if (projection.equals(delivered.get(player))) return;
        try {
            ServerPlayNetworking.send(player, projection);
            delivered.put(player, projection);
        } catch (RuntimeException failure) {
            Veiled.LOGGER.debug("Lobby tutorial delivery failed", failure);
        }
    }

    public Status status(UUID id) {
        if (!lobby.enabled()) return Status.UNAVAILABLE;
        var snapshot = progress.snapshot(id);
        if (snapshot == null) return switch (progress.state(id)) {
            case WRITING -> Status.WRITING;
            case INVALID -> Status.INVALID_CHECKPOINT;
            case UNAVAILABLE -> Status.STORAGE_UNAVAILABLE;
            default -> Status.LOADING;
        };
        var saved = snapshot.progress();
        if (saved == null) return Status.AVAILABLE;
        return switch (saved.disposition()) {
            case COMPLETED -> Status.COMPLETED;
            case SKIPPED -> Status.SKIPPED;
            case IN_PROGRESS, PAUSED -> {
                var lesson = TutorialLessonRegistry.resolve(saved.tutorialId(), saved.contentVersion());
                if (lesson == null || lesson.resume(saved) == null) yield Status.UNSUPPORTED;
                if (saved.disposition() == TutorialProgress.Disposition.PAUSED) yield Status.PAUSED;
                var operation = operations.get(id);
                yield operation != null && operation.active ? Status.ACTIVE : Status.RESUMABLE;
            }
        };
    }

    private void advance(Operation operation) {
        operation.active = false;
        UUID id = operation.player.getUUID();
        var prior = progress.snapshot(id);
        if (prior == null || prior.progress() == null) {
            retire(operation);
            return;
        }
        var completed = new HashSet<>(prior.progress().completedSteps());
        completed.add(operation.step.id());
        var next = operation.lesson.next(operation.step);
        if (next != null) {
            begin(operation.player, operation.attachment, prior, operation.lesson, next, completed);
            return;
        }
        progress.save(prior, new TutorialProgress(id, operation.lesson.id(), operation.lesson.version(), TutorialProgress.Disposition.COMPLETED,
            completed, operation.step.id()), outcome -> {
                if (!current(operation)) return;
                retire(operation);
                tell(operation.player, switch (outcome) {
                    case COMMITTED -> "completed";
                    case UNRESOLVED -> "storage_unavailable";
                    default -> "save_failed";
                });
            });
    }

    private void present(Operation operation) {
        operation.guidance = contexts.guidance(operation.player, "tutorial." + operation.step.id(),
            operation.region.destination());
        operation.player.sendSystemMessage(Component.translatable(operation.step.notice()));
        if (operation.inside && operation.step.requirement().policy() == TutorialLessonRegistry.ArrivalPolicy.ENTER_AFTER_START)
            tell(operation.player, "already_inside");
    }

    private void retire(Operation operation) {
        if (operation == null || !operations.remove(operation.player.getUUID(), operation)) return;
        contexts.clearGuidance(operation.player, operation.guidance);
    }

    public void disconnect(ServerPlayer player) {
        delivered.remove(player);
        var operation = operations.get(player.getUUID());
        if (operation != null && operation.player == player) retire(operation);
    }

    public void beginShutdown() {
        requireServerThread();
        stopping = true;
        progress.beginShutdown();
        delivered.clear();
        for (var operation : List.copyOf(operations.values())) retire(operation);
    }

    public DrainOutcome drain(ShutdownDeadline deadline) {
        requireServerThread();
        if (!deadline.await(server, progress::drainSettled)) {
            return DrainOutcome.retained("tutorial progress", "checkpoint workers still active");
        }
        return progress.hasUnresolvedWrites() ? DrainOutcome.retained("tutorial progress", "checkpoint outcome unresolved")
            : DrainOutcome.settled("tutorial progress");
    }

    private void requireServerThread() {
        if (!server.isSameThread()) throw new IllegalStateException("Tutorial operations require the server thread");
    }

    private static void tell(ServerPlayer player, String message) {
        player.sendSystemMessage(Component.translatable("veiled.tutorial." + message));
    }

    private static VeiledOperationException unavailable(String message) {
        return VeiledOperationException.translated("veiled.tutorial." + message);
    }
}
