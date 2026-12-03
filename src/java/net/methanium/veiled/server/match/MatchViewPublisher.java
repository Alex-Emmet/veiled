package net.methanium.veiled.server.match;

import net.methanium.veiled.game.session.contract.*;
import net.methanium.veiled.game.session.state.*;

import java.util.List;
import java.util.UUID;

import net.fabricmc.fabric.api.networking.v1.ServerPlayNetworking;
import net.methanium.veiled.game.session.state.GameSession;
import net.methanium.veiled.game.session.contract.MatchViews;
import net.methanium.veiled.game.participant.player.GamePlayer;
import net.methanium.veiled.network.projection.gameplay.PlayerViewService;
import net.methanium.veiled.network.payload.match.PublicMatchViewPayload;
import net.methanium.veiled.network.payload.match.PrivatePlayerViewPayload;
import net.methanium.veiled.network.view.gameplay.publicview.PublicMatchView;
import net.methanium.veiled.network.payload.match.SessionEndedPayload;
import net.minecraft.server.level.ServerPlayer;
import net.methanium.veiled.server.ServerRuntime;
import net.methanium.veiled.network.history.HistoryHead;
import net.methanium.veiled.network.history.HistoryPagePayload;
import net.methanium.veiled.network.history.HistoryRequestPayload;
import net.methanium.veiled.network.payload.gameplay.spatial.LocalLanternProxyPayload;
import net.methanium.veiled.network.payload.gameplay.spatial.LanternEmitterPayload;
import net.methanium.veiled.server.connection.history.MatchHistoryReader;
import net.methanium.veiled.server.item.physical.LanternLightManager;
import net.methanium.veiled.debug.performance.*;

public final class MatchViewPublisher implements MatchViews, net.methanium.veiled.server.observer.PublicSnapshotSource {
    private final GameSession session;
    private final MinecraftMatchHost minecraft;
    private final PlayerViewService views = new PlayerViewService();
    private PublicMatchView shared;
    private final MatchHistoryReader history;
    private int actionsRevision;
    private int declarationsRevision;
    private final net.methanium.veiled.server.observer.ObserverViewPublisher observerViews;
    private long revision;
    private long publicSnapshots;
    private long privateSnapshots;
    private final java.util.Map<UUID, Long> deliveredPublic = new java.util.HashMap<>();
    private final java.util.Set<UUID> deliveredLocator = new java.util.HashSet<>();
    private final java.util.Map<UUID, net.methanium.veiled.network.view.gameplay.publicview.MatchClockView> deliveredClocks = new java.util.HashMap<>();
    private record LanternDelivery(ServerPlayer recipient, long contextSequence,
            List<LocalLanternProxyPayload.Exposure> exposures) {}
    private final java.util.Map<UUID, LanternDelivery> deliveredLanterns = new java.util.HashMap<>();
    private record EmitterDelivery(ServerPlayer recipient, long contextSequence,
            LanternExposureProjector.Projection projection) {}
    private final java.util.Map<UUID, EmitterDelivery> deliveredEmitters = new java.util.HashMap<>();
    private long lanternRevision;

    public MatchViewPublisher(GameSession session, MinecraftMatchHost minecraft,
            net.methanium.veiled.server.observer.ObserverAccessSource observerAccess) {
        this.session = session;
        this.minecraft = minecraft;
        history = new MatchHistoryReader(session);
        observerViews = new net.methanium.veiled.server.observer.ObserverViewPublisher(session, this, observerAccess);
    }

    public void publish(UUID playerId) {
        ServerPlayer player = minecraft.player(playerId);
        GamePlayer gamePlayer = session.findPlayer(playerId);
        if (player == null || gamePlayer == null || gamePlayer.role() == null) return;

        var server = player.level().getServer();
        var manager = ServerRuntime.find(server);
        if (manager != null && manager.playerInputsAllowed(session))
            manager.participantNetwork().publishWindow(server, player, session);

        publishLocator(player);
        if (shared == null || actionsRevision != session.ledger().publicActionRevision()
                || declarationsRevision != session.ledger().publicDeclarationRevision()) rebuildPublic();
        if (!java.util.Objects.equals(deliveredPublic.get(playerId), shared.revision())) {
            try (var ignored = PerformanceTimer.start(PerformanceStage.NETWORK_PAYLOAD_SEND)) {
                publishPublic(player, false);
            }
            deliveredPublic.put(playerId, shared.revision());
            publicSnapshots++;
            deliveredClocks.put(playerId, new net.methanium.veiled.network.view.gameplay.publicview.MatchClockView(shared));
        } else {
            publishClock(player);
        }
        var knowledge = history.prepare(player, HistoryHead.Kind.KNOWLEDGE);
        net.methanium.veiled.network.view.gameplay.participant.PrivatePlayerView privateView;
        try (var ignored = PerformanceTimer.start(PerformanceStage.VIEW_PRIVATE_BUILD)) {
            privateView = views.buildPrivate(session, playerId, ++revision, shared, knowledge);
        }
        try (var ignored = PerformanceTimer.start(PerformanceStage.NETWORK_PAYLOAD_SEND)) {
            ServerPlayNetworking.send(player, new PrivatePlayerViewPayload(privateView));
        }
        history.announced(player, knowledge);
        privateSnapshots++;
    }

    public void publishAll() {
        rebuildPublic();
        RuntimeException failure = null;
        for (GamePlayer player : session.players()) {
            try {
                publish(player.id());
            } catch (RuntimeException recipientFailure) {
                if (failure == null) failure = recipientFailure;
                else if (failure != recipientFailure) failure.addSuppressed(recipientFailure);
            }
        }
        if (failure != null) throw failure;
    }

    void publishLanterns(LanternLightManager.LanternFrame frame) {
        var level = minecraft.runtimeLevel();
        var contextId = minecraft.spatialContext().id();
        var contexts = ServerRuntime.get(level.getServer()).spatialContexts();
        for (var participant : session.players()) {
            UUID playerId = participant.id();
            var previous = deliveredLanterns.get(playerId);
            var exposed = frame.hands().getOrDefault(playerId, List.of());
            if (exposed.isEmpty() && previous == null) continue;

            ServerPlayer player = minecraft.player(playerId);
            if (player == null || player.level() != level
                    || !ServerPlayNetworking.canSend(player, LocalLanternProxyPayload.TYPE)) {
                deliveredLanterns.remove(playerId);
                continue;
            }

            long contextSequence = contexts.current(player).contextSequence();
            if (!contexts.canPublishDependents(player, contextId, contextSequence)) {
                deliveredLanterns.remove(playerId);
                continue;
            }

            var exposures = LanternExposureProjector.project(frame, exposed);
            if (previous != null && previous.recipient() == player && previous.contextSequence() == contextSequence
                    && previous.exposures().equals(exposures)) {
                continue;
            }

            ServerPlayNetworking.send(player, new LocalLanternProxyPayload(session.matchId().value(), contextId.value(),
                contextSequence, level.dimension().identifier(), ++lanternRevision, player.getId(), exposures));
            if (exposures.isEmpty()) deliveredLanterns.remove(playerId);
            else deliveredLanterns.put(playerId, new LanternDelivery(player, contextSequence, exposures));
        }

        var currentRecipients = new java.util.HashSet<UUID>();
        for (var player : level.players()) {
            UUID id = player.getUUID();
            boolean participant = session.findPlayer(id) != null && minecraft.player(id) == player;
            boolean eligible = participant || observerViews.allowsPublicHistory(player);
            long sequence = contexts.current(player).contextSequence();
            if (!ServerPlayNetworking.canSend(player, LanternEmitterPayload.TYPE)
                    || !contexts.canPublishDependents(player, contextId, sequence)) continue;

            var previous = deliveredEmitters.get(id);
            var projection = eligible ? LanternExposureProjector.project(frame, player, participant)
                : new LanternExposureProjector.Projection(List.of(), List.of());
            if (!projection.emitters().isEmpty()) currentRecipients.add(id);
            if (previous == null && projection.emitters().isEmpty()) continue;
            if (previous != null && previous.recipient() == player && previous.contextSequence() == sequence
                    && previous.projection().equals(projection)) continue;

            ServerPlayNetworking.send(player, new LanternEmitterPayload(session.matchId().value(), contextId.value(),
                sequence, level.dimension().identifier(), ++lanternRevision, projection.emitters(), projection.groups()));
            if (!projection.emitters().isEmpty()) deliveredEmitters.put(id, new EmitterDelivery(player, sequence, projection));
        }
        deliveredEmitters.keySet().retainAll(currentRecipients);
    }

    public void publishObservers(java.util.Collection<ServerPlayer> observers) {
        observerViews.publish(observers);
        if (observers.isEmpty()) return;
        if (shared == null || session.currentTick() - shared.sampledTick() >= 20
                || observers.stream().anyMatch(player -> !deliveredPublic.containsKey(player.getUUID()))) rebuildPublic();
        for (ServerPlayer observer : observers) {
            publishLocator(observer);
            if (java.util.Objects.equals(deliveredPublic.get(observer.getUUID()), shared.revision())) continue;
            if (!observerViews.allowsPublicHistory(observer)) continue;
            publishPublic(observer, true);
            deliveredPublic.put(observer.getUUID(), shared.revision());
            deliveredClocks.put(observer.getUUID(), new net.methanium.veiled.network.view.gameplay.publicview.MatchClockView(shared));
        }
        for (var observer : observers) publishClock(observer);
    }

    public void forgetObserver(UUID id) { observerViews.forget(id); forgetDeliveryState(id); }

    public void refreshObserver(UUID id) {
        observerViews.refresh(id);
        forgetDeliveryState(id);
    }

    private void publishPublic(ServerPlayer player, boolean observer) {
        var actions = history.prepare(player, HistoryHead.Kind.PUBLIC_ACTIONS);
        var declarations = history.prepare(player, HistoryHead.Kind.PUBLIC_DECLARATIONS);
        var published = shared.withHistoryHeads(actions, declarations);
        if (observer) {
            ServerPlayNetworking.send(player, new net.methanium.veiled.network.payload.match.ObserverMatchViewPayload(published));
        } else {
            ServerPlayNetworking.send(player, new PublicMatchViewPayload(published));
        }
        history.announced(player, actions);
        history.announced(player, declarations);
    }

    public HistoryPagePayload readHistory(ServerPlayer player, HistoryRequestPayload request) {
        if (session.findPlayer(player.getUUID()) != null
                || request.head().kind() != HistoryHead.Kind.KNOWLEDGE && observerViews.allowsPublicHistory(player)) {
            return history.read(player, request);
        }
        return null;
    }

    private void publishLocator(ServerPlayer player) {
        if (deliveredLocator.contains(player.getUUID())) return;
        ServerPlayNetworking.send(player, new net.methanium.veiled.network.payload.gameplay.spatial.LocatorPresentationPayload(
            session.matchId().value(), session.config().locatorBarMode(), session.map().playArea().radius() * 2.0));
        deliveredLocator.add(player.getUUID());
    }

    private void publishClock(ServerPlayer player) {
        var clock = new net.methanium.veiled.network.view.gameplay.publicview.MatchClockView(shared);
        if (clock.equals(deliveredClocks.get(player.getUUID()))) return;
        ServerPlayNetworking.send(player, new net.methanium.veiled.network.payload.match.MatchClockPayload(clock));
        deliveredClocks.put(player.getUUID(), clock);
    }

    public String diagnostics() { return "revision=" + revision + ", public=" + publicSnapshots + ", private=" + privateSnapshots; }

    @Override public void refreshActionBindings(java.util.Set<UUID> players) {
        var handles = net.methanium.veiled.network.receiver.gameplay.ClientActionHandles.forSession(session);
        players.forEach(player -> handles.refresh(session, player));
    }

    @Override public PublicMatchView samplePublic() {
        rebuildPublic();
        return shared;
    }

    public java.util.OptionalLong publicRevisionForDiagnostics() {
        return shared == null ? java.util.OptionalLong.empty() : java.util.OptionalLong.of(shared.revision());
    }

    public net.methanium.veiled.server.observer.ObserverViewPublisher observerViews() { return observerViews; }

    private void rebuildPublic() {
        try (var ignored = PerformanceTimer.start(PerformanceStage.VIEW_PUBLIC_BUILD)) {
            var candidate = views.buildPublic(session, revision + 1, false);
            int nextActions = session.ledger().publicActionRevision();
            int nextDeclarations = session.ledger().publicDeclarationRevision();
            if (candidate.sameContent(shared) && actionsRevision == nextActions && declarationsRevision == nextDeclarations) {
                shared = candidate.withRevision(shared.revision());
            }
            else {
                revision++;
                shared = candidate;
            }
            actionsRevision = nextActions;
            declarationsRevision = nextDeclarations;
        }
    }

    @Override
    public void resynchronize(UUID playerId) {
        deliveredLocator.remove(playerId);
        rebuildPublic();
        deliveredPublic.remove(playerId);
        publish(playerId);
    }

    public void sessionEnded(UUID playerId) {
        forgetDeliveryState(playerId);
        ServerPlayer player = minecraft.player(playerId);
        if (player == null) return;
        try {
            ServerPlayNetworking.send(player, new SessionEndedPayload(session.matchId().value()));
        } catch (RuntimeException failure) {
            net.methanium.veiled.Veiled.LOGGER.warn(
                "Could not deliver session-ended notification for match {} to player {}; lifecycle reconciliation will recover",
                session.matchId(), playerId, failure);
        }
    }

    private void forgetDeliveryState(UUID playerId) {
        history.forget(playerId);
        deliveredLanterns.remove(playerId);
        deliveredLocator.remove(playerId);
        deliveredPublic.remove(playerId);
        deliveredClocks.remove(playerId);
    }
}
