package net.methanium.veiled.server.observer;

import net.methanium.veiled.game.knowledge.information.value.*;

import net.methanium.veiled.game.session.state.*;

import java.util.Collection;
import java.util.HashMap;
import java.util.Map;
import java.util.UUID;
import net.fabricmc.fabric.api.networking.v1.ServerPlayNetworking;
import net.methanium.veiled.game.session.state.GameSession;
import net.methanium.veiled.game.mechanics.meeting.MeetingDisplaySnapshot;
import net.methanium.veiled.network.payload.observer.ObserverMeetingPayload;
import net.methanium.veiled.network.view.gameplay.publicview.PublicMatchView;
import net.minecraft.server.level.ServerPlayer;

public final class ObserverViewPublisher {
    private record Delivery(UUID association, long meetingRevision, long publicRevision, long eventRevision, long sampledTick) {}
    private final GameSession session;
    private final PublicSnapshotSource publicSnapshots;
    private final ObserverAccessSource access;
    private final java.util.function.Function<UUID, ObserverToolkitService.Binding> bindings;
    private final Map<UUID, Delivery> delivered = new HashMap<>();
    private final Map<UUID, Long> resynchronizedAt = new HashMap<>();
    private record GrimoireDelivery(UUID requestId, long grimoireRevision, long publicRevision) {}
    private final Map<UUID, net.methanium.veiled.network.payload.observer.ObserverReferencePayload> subscriptions = new HashMap<>();
    private final Map<UUID, GrimoireDelivery> deliveredGrimoire = new HashMap<>();
    private net.methanium.veiled.game.knowledge.information.value.InformationValue previousGrimoire;
    private long grimoireRevision;
    private MeetingDisplaySnapshot previousMeeting;
    private long meetingRevision;
    private final ObserverEventProjector events = new ObserverEventProjector();

    public ObserverViewPublisher(GameSession session, PublicSnapshotSource publicSnapshots, ObserverAccessSource access,
            java.util.function.Function<UUID, ObserverToolkitService.Binding> bindings) {
        this.session = session;
        this.publicSnapshots = publicSnapshots;
        this.access = access;
        this.bindings = bindings;
    }

    public void publish(Collection<ServerPlayer> observers) {
        publish(observers, true);
    }

    private void publish(Collection<ServerPlayer> observers, boolean reconcileMembership) {
        // Reconcile at the controller publication boundary even with no recipients.
        events.advance(session.ledger());
        var meeting = session.meeting().displaySnapshot();
        if (meeting == null ? previousMeeting != null : !meeting.sameContent(previousMeeting)) meetingRevision++;
        previousMeeting = meeting;
        if (!subscriptions.isEmpty()) reconcileGrimoire();
        if (observers.isEmpty()) {
            if (reconcileMembership) delivered.clear();
            return;
        }
        PublicMatchView publicView = publicSnapshots.samplePublic();
        // Sample again after the public projection, at the same authoritative boundary.
        meeting = session.meeting().displaySnapshot();
        for (var player : observers) {
            var frame = access.capture(player);
            if (!authorized(frame)) { forget(player.getUUID()); continue; }
            publishGrimoire(player, frame, publicView);
            var previous = delivered.get(player.getUUID());
            boolean changed = previous == null || !previous.association().equals(frame.entry().observerSessionId())
                || previous.meetingRevision() != meetingRevision || previous.publicRevision() != publicView.revision()
                || previous.eventRevision() != events.revision();
            boolean runningClock = meeting != null && meeting.currentVoter() != null && !meeting.settling()
                && !publicView.paused();
            if (!changed && (!runningClock || publicView.sampledTick() - previous.sampledTick() < 20)) continue;
            ServerPlayNetworking.send(player, new ObserverMeetingPayload(frame.roomEpoch(),
                frame.entry().observerSessionId(), meetingRevision, publicView, meeting, events.revision(), events.snapshot()));
            delivered.put(player.getUUID(), new Delivery(frame.entry().observerSessionId(), meetingRevision,
                publicView.revision(), events.revision(), publicView.sampledTick()));
        }
        if (reconcileMembership) {
            var active = observers.stream().map(ServerPlayer::getUUID).collect(java.util.stream.Collectors.toSet());
            delivered.keySet().retainAll(active);
        }
    }

    public boolean allowsPublicHistory(ServerPlayer player) {
        return authorized(access.capture(player));
    }

    private boolean authorized(ObserverAccessFrame frame) {
        return frame.session() == session && frame.currentConnection() && frame.currentMatchLevel()
            && !frame.evacuationPending() && !frame.matchTerminating() && !session.finished()
            && frame.entry() != null && frame.entry().matchId().equals(session.matchId())
            && (!frame.entry().administrative() || frame.administrativePermission());
    }

    public void resynchronize(ServerPlayer player,
            net.methanium.veiled.network.payload.observer.RequestObserverResynchronizationPayload request) {
        var frame = access.capture(player);
        if (!authorized(frame) || !frame.roomEpoch().equals(request.roomEpoch())
                || !session.matchId().value().equals(request.matchId())
                || !frame.entry().observerSessionId().equals(request.observerSessionId())) return;
        Long previous = resynchronizedAt.get(player.getUUID());
        long now = System.nanoTime();
        if (previous != null && now - previous < java.util.concurrent.TimeUnit.SECONDS.toNanos(1)) return;
        resynchronizedAt.put(player.getUUID(), now);
        delivered.remove(player.getUUID());
        publish(java.util.List.of(player), false);
    }

    public void subscribe(ServerPlayer player, net.methanium.veiled.network.payload.observer.ObserverReferencePayload request) {
        subscriptions.put(player.getUUID(), request);
        deliveredGrimoire.remove(player.getUUID());
        reconcileGrimoire();
        publishGrimoire(player, access.capture(player), publicSnapshots.samplePublic());
    }

    public void close(UUID playerId, net.methanium.veiled.network.payload.observer.ObserverReferencePayload request) {
        var active = subscriptions.get(playerId);
        if (active != null && active.requestId().equals(request.requestId())
                && active.observerSessionId().equals(request.observerSessionId())
                && active.roomEpoch().equals(request.roomEpoch())) {
            subscriptions.remove(playerId);
            deliveredGrimoire.remove(playerId);
        }
    }

    private void reconcileGrimoire() {
        var next = session.grimoire().snapshot();
        if (!next.equals(previousGrimoire)) { previousGrimoire = next; grimoireRevision++; }
    }

    private void publishGrimoire(ServerPlayer player, ObserverAccessFrame frame, PublicMatchView publicView) {
        var request = subscriptions.get(player.getUUID());
        if (request == null) return;
        try {
            var binding = bindings.apply(player.getUUID());
            ObserverReferenceAccess.requireTool(access, player, request, binding);
        } catch (IllegalArgumentException expired) { subscriptions.remove(player.getUUID()); deliveredGrimoire.remove(player.getUUID()); return; }
        var sample = new GrimoireDelivery(request.requestId(), grimoireRevision, publicView.revision());
        if (sample.equals(deliveredGrimoire.get(player.getUUID()))) return;
        ServerPlayNetworking.send(player, new net.methanium.veiled.network.payload.observer.ObserverGrimoirePayload(
            frame.roomEpoch(), frame.entry().observerSessionId(), request.requestId(), grimoireRevision,
            publicView, previousGrimoire));
        deliveredGrimoire.put(player.getUUID(), sample);
    }

    public void refresh(UUID playerId) {
        delivered.remove(playerId);
        deliveredGrimoire.remove(playerId);
    }

    public void forget(UUID playerId) {
        refresh(playerId);
        resynchronizedAt.remove(playerId);
        subscriptions.remove(playerId);
    }
}
