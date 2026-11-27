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
import net.methanium.veiled.server.item.inventory.ObserverInventoryMenu;
import net.minecraft.server.level.ServerPlayer;

public final class ObserverViewPublisher {
    private record Delivery(UUID association, long meetingRevision, long publicRevision, long eventRevision, long sampledTick) {}
    private final GameSession session;
    private final PublicSnapshotSource publicSnapshots;
    private final ObserverAccessSource access;
    private final Map<UUID, Delivery> delivered = new HashMap<>();
    private final Map<UUID, Long> resynchronizedAt = new HashMap<>();
    private record GrimoireDelivery(UUID requestId, long grimoireRevision, long publicRevision) {}
    private final Map<UUID, GrimoireDelivery> deliveredGrimoire = new HashMap<>();
    private net.methanium.veiled.game.knowledge.information.value.InformationValue previousGrimoire;
    private long grimoireRevision;
    private MeetingDisplaySnapshot previousMeeting;
    private long meetingRevision;
    private final ObserverEventProjector events = new ObserverEventProjector();

    public ObserverViewPublisher(GameSession session, PublicSnapshotSource publicSnapshots, ObserverAccessSource access) {
        this.session = session;
        this.publicSnapshots = publicSnapshots;
        this.access = access;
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
        if (observers.isEmpty()) {
            if (reconcileMembership) {
                delivered.clear();
                deliveredGrimoire.clear();
            }
            return;
        }
        PublicMatchView publicView = publicSnapshots.samplePublic();
        // Sample again after the public projection, at the same authoritative boundary.
        meeting = session.meeting().displaySnapshot();
        boolean grimoireSampled = false;
        for (var player : observers) {
            var frame = access.capture(player);
            if (!authorized(frame)) { forget(player.getUUID()); continue; }
            if (player.containerMenu instanceof ObserverInventoryMenu menu && menu.openingData().matches(frame)) {
                if (!grimoireSampled) {
                    reconcileGrimoire();
                    grimoireSampled = true;
                }
                publishGrimoire(player, frame, publicView, menu.openingData().requestId());
            } else {
                deliveredGrimoire.remove(player.getUUID());
            }
            var previous = delivered.get(player.getUUID());
            boolean changed = previous == null || !previous.association().equals(frame.entry().observerSessionId())
                || previous.meetingRevision() != meetingRevision || previous.publicRevision() != publicView.revision()
                || previous.eventRevision() != events.revision();
            boolean runningClock = meeting != null && meeting.currentVoter() != null && !meeting.settling()
                && !publicView.paused();
            if (!changed && (!runningClock || publicView.sampledTick() - previous.sampledTick() < 20)) continue;
            if (!ServerPlayNetworking.canSend(player, ObserverMeetingPayload.TYPE)) continue;
            ServerPlayNetworking.send(player, new ObserverMeetingPayload(frame.roomEpoch(),
                frame.entry().observerSessionId(), meetingRevision, publicView, meeting, events.revision(), events.snapshot()));
            delivered.put(player.getUUID(), new Delivery(frame.entry().observerSessionId(), meetingRevision,
                publicView.revision(), events.revision(), publicView.sampledTick()));
        }
        if (reconcileMembership) {
            var active = observers.stream().map(ServerPlayer::getUUID).collect(java.util.stream.Collectors.toSet());
            delivered.keySet().retainAll(active);
            deliveredGrimoire.keySet().retainAll(active);
        }
    }

    public boolean allowsPublicHistory(ServerPlayer player) {
        return authorized(access.capture(player));
    }

    private boolean authorized(ObserverAccessFrame frame) {
        return frame.session() == session && frame.authorized();
    }

    public void resynchronize(ServerPlayer player,
            net.methanium.veiled.network.payload.observer.RequestObserverResynchronizationPayload request) {
        var frame = access.capture(player);
        if (frame.session() != session || !frame.matches(request.roomEpoch(), request.matchId(), request.observerSessionId())) return;
        Long previous = resynchronizedAt.get(player.getUUID());
        long now = System.nanoTime();
        if (previous != null && now - previous < java.util.concurrent.TimeUnit.SECONDS.toNanos(1)) return;
        resynchronizedAt.put(player.getUUID(), now);
        delivered.remove(player.getUUID());
        publish(java.util.List.of(player), false);
    }

    private void reconcileGrimoire() {
        var next = session.grimoire().snapshot();
        if (!next.equals(previousGrimoire)) { previousGrimoire = next; grimoireRevision++; }
    }

    private void publishGrimoire(ServerPlayer player, ObserverAccessFrame frame, PublicMatchView publicView, UUID requestId) {
        var sample = new GrimoireDelivery(requestId, grimoireRevision, publicView.revision());
        if (sample.equals(deliveredGrimoire.get(player.getUUID()))) return;
        ServerPlayNetworking.send(player, new net.methanium.veiled.network.payload.observer.ObserverGrimoirePayload(
            frame.roomEpoch(), frame.entry().observerSessionId(), requestId, grimoireRevision,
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
    }
}
