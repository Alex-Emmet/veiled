package net.methanium.veiled.tutorial;

import java.util.*;
import java.util.concurrent.CompletableFuture;
import net.methanium.veiled.server.spatial.PlayerSpatialContexts;
import net.methanium.veiled.server.spatial.VoiceRoutingRegistry;
import net.methanium.veiled.spatial.SpatialContextId;
import net.methanium.veiled.world.WorldHost;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerPlayer;

/** Per-player evidence ownership and durable admission policy. Lesson order belongs to content. */
public final class TutorialService {
    private record Run(UUID id, long revision, SpatialContextId context, long epoch, String objective, long objectiveRevision,
            java.util.function.Consumer<TutorialEvidence> evidence) {}
    private final MinecraftServer server;
    private final WorldHost worlds;
    private final TutorialProgressStore store;
    private final PlayerSpatialContexts contexts;
    private final java.util.function.Predicate<UUID> mayStart;
    private final Runnable eligibilityChanged;
    private final Map<UUID, TutorialProgress> progress = new HashMap<>();
    private final Set<UUID> writing = new HashSet<>();
    private final Map<UUID, Run> runs = new HashMap<>();
    private final Map<UUID, Set<String>> regions = new HashMap<>();
    private final Map<UUID, Long> runRevisions = new HashMap<>();
    private final Map<UUID, net.methanium.veiled.network.payload.spatial.TutorialNoticePayload> notices = new HashMap<>();
    private final Map<UUID, String> expectedScreens = new HashMap<>();
    public TutorialService(MinecraftServer server, WorldHost worlds, TutorialProgressStore store,
            PlayerSpatialContexts contexts, java.util.function.Predicate<UUID> mayStart, Runnable eligibilityChanged) {
        this.server = server; this.worlds = worlds; this.store = store; this.contexts = contexts;
        this.mayStart = mayStart; this.eligibilityChanged = eligibilityChanged;
        try { progress.putAll(store.load()); }
        catch (java.io.IOException | RuntimeException failure) { throw new IllegalStateException("Cannot load durable tutorial admission policy", failure); }
    }
    public boolean blocksAdmission(UUID player) {
        var saved = progress.get(player);
        return writing.contains(player) || saved != null && saved.disposition().blocksMatchAdmission();
    }
    public Optional<TutorialProgress> progress(UUID player) { return Optional.ofNullable(progress.get(player)); }
    public CompletableFuture<Void> checkpoint(TutorialProgress next) {
        if (!server.isSameThread()) throw new IllegalStateException("Tutorial transitions require server thread");
        if (!writing.add(next.playerId())) throw new IllegalStateException("Tutorial checkpoint write already pending");
        eligibilityChanged.run();
        return worlds.submitArtifact(net.methanium.veiled.debug.performance.PerformanceStage.ACOUSTIC_ARTIFACT_WRITE, () -> {
            store.save(next); return null;
        }).handleAsync((ignored, failure) -> {
            writing.remove(next.playerId());
            if (failure == null) {
                progress.put(next.playerId(), next);
                if (next.disposition() != TutorialDisposition.IN_PROGRESS) suspend(next.playerId());
            }
            eligibilityChanged.run();
            if (failure != null) throw new java.util.concurrent.CompletionException(failure);
            return null;
        }, server);
    }
    public CompletableFuture<UUID> begin(ServerPlayer player, TutorialProgress initial, String objective, long objectiveRevision,
            java.util.function.Consumer<TutorialEvidence> evidence) {
        if (!player.getUUID().equals(initial.playerId()) || !mayStart.test(player.getUUID())
                || initial.disposition() != TutorialDisposition.IN_PROGRESS) throw new IllegalStateException("Tutorial admission is unavailable");
        var attachment = contexts.current(player);
        var view = attachment.context().orElseThrow(() -> new IllegalStateException("Tutorial requires a lobby context"));
        if (view.kind() != net.methanium.veiled.spatial.SpatialContextKind.PUBLIC_LOBBY) throw new IllegalStateException("Tutorial requires the public lobby");
        var member = VoiceRoutingRegistry.forServer(server).snapshot().endpoint(player);
        if (member == null || !view.id().equals(member.contextId()) || !member.mayTransmit()) throw new IllegalStateException("Tutorial membership is not ready");
        if (objective.isBlank() || objective.length() > 80 || objectiveRevision < 0) throw new IllegalArgumentException("Invalid tutorial objective");
        var run = new Run(UUID.randomUUID(), runRevisions.merge(player.getUUID(), 1L, Long::sum), view.id(), member.epoch(), objective, objectiveRevision, evidence);
        return checkpoint(initial).thenApplyAsync(ignored -> {
            if (!contexts.matches(player, view.id(), attachment.contextSequence()) || server.getPlayerList().getPlayer(player.getUUID()) != player)
                throw new java.util.concurrent.CancellationException("Tutorial connection changed while saving its checkpoint");
            suspend(player.getUUID()); runs.put(player.getUUID(), run); regions.remove(player.getUUID());
            return run.id();
        }, server);
    }
    public void suspend(UUID player) {
        var run = runs.remove(player); regions.remove(player); expectedScreens.remove(player);
        notices.remove(player);
        var connected = server.getPlayerList().getPlayer(player);
        if (run != null && connected != null) {
            var attachment = contexts.current(connected);
            if (attachment.context().map(view -> view.id().equals(run.context())).orElse(false))
                net.fabricmc.fabric.api.networking.v1.ServerPlayNetworking.send(connected,
                    new net.methanium.veiled.network.payload.spatial.TutorialNoticePayload(run.context().value(), attachment.contextSequence(),
                        run.id(), run.revision(), run.objective(), run.objectiveRevision() + 1, UUID.randomUUID(), "", "", List.of(), "", 0, true));
        }
    }
    public void expectScreen(UUID player, UUID runId, String screenId) {
        var run = runs.get(player);
        if (run == null || !run.id().equals(runId) || screenId.isBlank() || screenId.length() > 80) throw new IllegalArgumentException("Invalid tutorial screen binding");
        expectedScreens.put(player, screenId);
    }
    public void observedScreen(ServerPlayer player, net.methanium.veiled.network.payload.spatial.TutorialScreenObservedPayload payload) {
        var run = runs.get(player.getUUID());
        if (run == null || !run.id().equals(payload.runId()) || !run.objective().equals(payload.objectiveId())
                || !payload.screenId().equals(expectedScreens.get(player.getUUID()))
                || !contexts.matches(player, new SpatialContextId(payload.contextId()), payload.contextSequence())) return;
        accept(run.id(), payload.objectiveRevision(), new TutorialEvidence.ObservedScreen(player.getUUID(), run.context(), run.epoch(), payload.screenId()));
    }
    public void notice(ServerPlayer player, UUID runId, String titleKey, String textKey, List<String> arguments, String registeredSound, int lifetimeTicks) {
        var run = runs.get(player.getUUID());
        if (run == null || !run.id().equals(runId)) throw new IllegalArgumentException("Tutorial run changed");
        var attachment = contexts.current(player);
        if (!attachment.context().map(view -> view.id().equals(run.context())).orElse(false)) throw new IllegalStateException("Tutorial context changed");
        var notice = new net.methanium.veiled.network.payload.spatial.TutorialNoticePayload(run.context().value(), attachment.contextSequence(),
            run.id(), run.revision(), run.objective(), run.objectiveRevision(), UUID.randomUUID(), titleKey, textKey, arguments, registeredSound, lifetimeTicks, false);
        notices.put(player.getUUID(), notice);
        net.fabricmc.fabric.api.networking.v1.ServerPlayNetworking.send(player, notice);
    }
    public void replay(ServerPlayer player) {
        var previous = notices.get(player.getUUID());
        if (previous == null) throw new IllegalStateException("No tutorial cue to replay");
        notice(player, previous.runId(), previous.titleKey(), previous.textKey(), previous.arguments(), previous.soundId(), previous.lifetimeTicks());
    }
    public CompletableFuture<Void> disposition(UUID player, TutorialDisposition disposition) {
        var previous = progress.get(player);
        if (previous == null) throw new IllegalStateException("No tutorial checkpoint");
        return checkpoint(new TutorialProgress(player, previous.tutorialId(), previous.contentVersion(), disposition, previous.completedSteps(), previous.checkpointId()));
    }
    public void tick(net.methanium.veiled.server.lobby.PublicLobbyRuntime lobby) {
        for (var player : lobby.occupants()) {
            var run = runs.get(player.getUUID());
            if (run == null) continue;
            var member = VoiceRoutingRegistry.forServer(server).snapshot().endpoint(player);
            if (member == null || member.epoch() != run.epoch() || !run.context().equals(member.contextId())) { suspend(player.getUUID()); continue; }
            var inside = new HashSet<String>();
            for (var region : lobby.release().definition().spatial().triggerVolumes()) if (region.contains(player.getX(), player.getY(), player.getZ())) inside.add(region.id());
            var previous = regions.getOrDefault(player.getUUID(), Set.of());
            for (var id : inside.stream().sorted().toList()) if (!previous.contains(id))
                accept(run.id(), run.objectiveRevision(), new TutorialEvidence.EnteredRegion(player.getUUID(), run.context(), member.epoch(), id));
            if (runs.get(player.getUUID()) == run) regions.put(player.getUUID(), Set.copyOf(inside));
        }
    }
    public boolean accept(UUID runId, long objectiveRevision, TutorialEvidence evidence) {
        var run = runs.get(evidence.playerId());
        if (run == null || !run.id().equals(runId) || run.objectiveRevision() != objectiveRevision
                || !run.context().equals(evidence.contextId()) || run.epoch() != evidence.membershipEpoch()) return false;
        var player = server.getPlayerList().getPlayer(evidence.playerId());
        if (player == null || !contexts.current(player).context().map(view -> view.id().equals(run.context())
                && view.dimension().equals(player.level().dimension().identifier().toString())).orElse(false)) return false;
        var member = VoiceRoutingRegistry.forServer(server).snapshot().endpoint(player);
        if (member == null || member.epoch() != run.epoch() || !member.mayTransmit()) return false;
        if (evidence instanceof TutorialEvidence.EnteredRegion entered) {
            var lobby = net.methanium.veiled.server.ServerRuntime.get(server).publicLobby().readyLobby().orElse(null);
            if (lobby == null || lobby.release().definition().spatial().triggerVolumes().stream().noneMatch(region -> region.id().equals(entered.regionId())
                    && region.contains(player.getX(), player.getY(), player.getZ()))) return false;
        }
        run.evidence().accept(evidence);
        return true;
    }
    public void shutdown() { for (var player : List.copyOf(runs.keySet())) suspend(player); }
}
