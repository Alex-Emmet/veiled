package net.methanium.veiled.tutorial;

import java.io.IOException;
import java.nio.file.Path;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.function.Predicate;
import net.fabricmc.fabric.api.networking.v1.ServerPlayNetworking;
import net.methanium.veiled.Veiled;
import net.methanium.veiled.infrastructure.voice.SpatialVoiceSnapshot;
import net.methanium.veiled.network.payload.spatial.LobbyTutorialActionPayload;
import net.methanium.veiled.network.payload.spatial.LobbyTutorialActionPayload.Action;
import net.methanium.veiled.network.payload.spatial.LobbyTutorialStatusPayload;
import net.methanium.veiled.network.payload.spatial.LobbyTutorialStatusPayload.Status;
import net.methanium.veiled.debug.performance.PerformanceStage;
import net.methanium.veiled.infrastructure.world.WorldHost;
import net.methanium.veiled.server.lobby.PublicLobbyCoordinator;
import net.methanium.veiled.server.lobby.PublicLobbyRuntime;
import net.methanium.veiled.server.runtime.VeiledOperationException;
import net.methanium.veiled.server.spatial.PlayerSpatialContexts;
import net.methanium.veiled.server.spatial.VoiceRoutingRegistry;
import net.methanium.veiled.spatial.GuidanceTarget;
import net.methanium.veiled.spatial.SpatialContextId;
import net.methanium.veiled.spatial.SpatialContextKind;
import net.minecraft.network.chat.Component;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerPlayer;

public final class TutorialOrchestrator {
    private record Attachment(PublicLobbyRuntime lobby, SpatialContextId context, long sequence, long voiceEpoch) {}

    private static final class Operation {
        final ServerPlayer player;
        final Attachment attachment;
        final TutorialLessonRegistry.Lesson lesson;
        final TutorialLessonRegistry.Step step;
        final TutorialLessonRegistry.Region region;
        boolean active;
        boolean inside;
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
    private final WorldHost worlds;
    private final PublicLobbyCoordinator lobby;
    private final PlayerSpatialContexts contexts;
    private final Predicate<UUID> mayStart;
    private final Runnable eligibilityChanged;
    private final TutorialProgressStore store;
    private final Map<UUID, TutorialProgress> progress;
    private final Map<UUID, Operation> operations = new HashMap<>();
    private final Map<ServerPlayer, LobbyTutorialStatusPayload> delivered = new java.util.IdentityHashMap<>();
    private final Set<UUID> writing = new HashSet<>();
    private boolean stopping;

    public TutorialOrchestrator(MinecraftServer server, WorldHost worlds, PublicLobbyCoordinator lobby,
            PlayerSpatialContexts contexts, Path directory, Predicate<UUID> mayStart, Runnable eligibilityChanged) {
        this.server = server;
        this.worlds = worlds;
        this.lobby = lobby;
        this.contexts = contexts;
        this.mayStart = mayStart;
        this.eligibilityChanged = eligibilityChanged;
        store = new TutorialProgressStore(directory);
        try {
            progress = lobby.enabled() ? store.load() : new HashMap<>();
        } catch (IOException | RuntimeException failure) {
            throw new IllegalStateException("Could not load tutorial progress", failure);
        }
    }

    public boolean blocksAdmission(UUID id) {
        var saved = progress.get(id);
        return writing.contains(id) || saved != null && saved.disposition().blocksAdmission();
    }

    public void run(ServerPlayer player, Action action) {
        requireServerThread();
        Attachment attachment = attach(player);
        if (attachment == null) throw unavailable("unavailable");
        UUID id = player.getUUID();
        if (writing.contains(id)) throw unavailable("writing");
        var saved = progress.get(id);
        switch (action) {
            case START -> {
                if (saved != null && saved.disposition().blocksAdmission()) throw unavailable("use_resume");
                var lesson = TutorialLessonRegistry.INTRODUCTION;
                begin(player, attachment, lesson, lesson.steps().getFirst(), Set.of());
            }
            case RESUME -> {
                if (saved == null || !saved.disposition().blocksAdmission()) throw unavailable("no_checkpoint");
                var lesson = TutorialLessonRegistry.resolve(saved.tutorialId(), saved.contentVersion());
                var step = lesson == null ? null : lesson.resume(saved);
                if (step == null) throw unavailable("unsupported");
                begin(player, attachment, lesson, step, saved.completedSteps());
            }
            case PAUSE, SKIP -> {
                if (saved == null || !saved.disposition().blocksAdmission()) throw unavailable("no_checkpoint");
                var target = action == Action.PAUSE ? TutorialProgress.Disposition.PAUSED : TutorialProgress.Disposition.SKIPPED;
                var operation = operations.get(id);
                if (operation != null) operation.active = false;
                save(new TutorialProgress(id, saved.tutorialId(), saved.contentVersion(), target,
                    saved.completedSteps(), saved.checkpointId()), success -> {
                    if (success) retire(operation);
                    else if (operation != null && current(operation)) operation.active = true;
                    if (attachment.equals(attach(player)))
                        tell(player, success ? target.name().toLowerCase(java.util.Locale.ROOT) : "save_failed");
                });
            }
            case REPLAY -> {
                var operation = operations.get(id);
                if (operation == null || !operation.active || !current(operation)) throw unavailable("use_resume");
                present(operation);
            }
        }
    }

    public void request(ServerPlayer player, LobbyTutorialActionPayload request) {
        try {
            if (!contexts.matches(player, new SpatialContextId(request.contextId()), request.sequence())) throw unavailable("stale");
            run(player, request.action());
        } catch (VeiledOperationException failure) {
            failure.messages().forEach(player::sendSystemMessage);
        }
    }

    private Attachment attach(ServerPlayer player) {
        return attach(player, VoiceRoutingRegistry.forServer(server).snapshot());
    }

    private Attachment attach(ServerPlayer player, SpatialVoiceSnapshot routing) {
        if (stopping || !mayStart.test(player.getUUID())) return null;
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

    private void begin(ServerPlayer player, Attachment attachment, TutorialLessonRegistry.Lesson lesson,
            TutorialLessonRegistry.Step step, Set<String> completed) {
        var operation = new Operation(player, attachment, lesson, step);
        UUID id = player.getUUID();
        retire(operations.get(id));
        operations.put(id, operation);
        var next = new TutorialProgress(id, lesson.id(), lesson.version(), TutorialProgress.Disposition.IN_PROGRESS, completed, step.id());
        save(next, success -> {
            if (!current(operation)) {
                retire(operation);
                return;
            }
            if (!success) {
                retire(operation);
                tell(player, "save_failed");
            } else if (next.equals(progress.get(id))) {
                operation.active = true;
                operation.inside = operation.inside();
                present(operation);
            }
        });
    }

    public void tick() {
        if (stopping || !lobby.enabled()) return;
        for (var operation : List.copyOf(operations.values())) {
            if (!current(operation)) {
                retire(operation);
                continue;
            }
            if (!operation.active) continue;
            boolean inside = operation.inside();
            boolean entered = inside && !operation.inside;
            operation.inside = inside;
            if (entered && operation.step.requirement().accepts(
                    new TutorialLessonRegistry.EnteredRegion(operation.region.id()))) advance(operation);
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

    private Status status(UUID id) {
        if (writing.contains(id)) return Status.WRITING;
        var saved = progress.get(id);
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
        var completed = new HashSet<>(progress.get(id).completedSteps());
        completed.add(operation.step.id());
        var next = operation.lesson.next(operation.step);
        if (next != null) {
            begin(operation.player, operation.attachment, operation.lesson, next, completed);
            return;
        }
        save(new TutorialProgress(id, operation.lesson.id(), operation.lesson.version(), TutorialProgress.Disposition.COMPLETED,
            completed, operation.step.id()), success -> {
                if (!current(operation)) return;
                if (success) retire(operation);
                else operation.active = true;
                tell(operation.player, success ? "completed" : "save_failed");
            });
    }

    private void save(TutorialProgress next, java.util.function.Consumer<Boolean> continuation) {
        UUID id = next.playerId();
        if (!writing.add(id)) throw unavailable("writing");
        java.util.concurrent.CompletableFuture<Void> write;
        try {
            eligibilityChanged.run();
            write = worlds.submitArtifact(PerformanceStage.ACOUSTIC_ARTIFACT_WRITE, () -> {
                store.save(next);
                return null;
            });
        } catch (RuntimeException failure) {
            finished(next, continuation, failure);
            return;
        }
        write.whenCompleteAsync((ignored, failure) -> finished(next, continuation, failure), server);
    }

    private void finished(TutorialProgress next, java.util.function.Consumer<Boolean> continuation, Throwable failure) {
        if (failure == null) progress.put(next.playerId(), next);
        else Veiled.LOGGER.error("Could not save tutorial checkpoint for {}", next.playerId(), failure);
        writing.remove(next.playerId());
        eligibilityChanged.run();
        continuation.accept(failure == null);
    }

    private void present(Operation operation) {
        operation.guidance = contexts.guidance(operation.player, "tutorial." + operation.step.id(),
            operation.region.destination());
        operation.player.sendSystemMessage(Component.translatable(operation.step.notice()));
        if (operation.inside) tell(operation.player, "already_inside");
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
        delivered.clear();
        for (var operation : List.copyOf(operations.values())) retire(operation);
    }

    public void drain() {
        requireServerThread();
        server.managedBlock(writing::isEmpty);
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
