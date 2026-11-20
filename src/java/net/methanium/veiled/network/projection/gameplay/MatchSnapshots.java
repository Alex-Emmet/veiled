package net.methanium.veiled.network.projection.gameplay;

import net.methanium.veiled.network.*;
import net.methanium.veiled.network.codec.cartography.*;
import net.methanium.veiled.network.codec.common.*;
import net.methanium.veiled.network.codec.gameplay.*;
import net.methanium.veiled.network.codec.reference.*;
import net.methanium.veiled.network.codec.setup.*;
import net.methanium.veiled.network.payload.gameplay.action.*;
import net.methanium.veiled.network.payload.gameplay.feedback.*;
import net.methanium.veiled.network.payload.gameplay.meeting.*;
import net.methanium.veiled.network.payload.gameplay.shop.*;
import net.methanium.veiled.network.payload.gameplay.spatial.*;
import net.methanium.veiled.network.payload.setup.map.*;
import net.methanium.veiled.network.payload.setup.room.*;
import net.methanium.veiled.network.payload.setup.roster.*;
import net.methanium.veiled.network.payload.setup.settings.*;
import net.methanium.veiled.network.payload.setup.snapshot.*;
import net.methanium.veiled.network.projection.gameplay.*;
import net.methanium.veiled.network.projection.reference.*;
import net.methanium.veiled.network.receiver.documents.*;
import net.methanium.veiled.network.receiver.gameplay.*;
import net.methanium.veiled.network.receiver.inventory.*;
import net.methanium.veiled.network.receiver.mapeditor.*;
import net.methanium.veiled.network.receiver.photography.*;
import net.methanium.veiled.network.receiver.setup.*;
import net.methanium.veiled.network.receiver.spatial.*;


import java.util.UUID;
import net.methanium.veiled.network.view.gameplay.*;
import net.methanium.veiled.network.view.gameplay.publicview.*;
import net.methanium.veiled.network.view.gameplay.participant.*;
import net.methanium.veiled.network.view.setup.settings.*;
import net.methanium.veiled.network.view.setup.roster.*;
import net.methanium.veiled.network.view.setup.room.*;
import net.methanium.veiled.network.view.cartography.*;
import net.methanium.veiled.network.view.reference.*;
import net.methanium.veiled.network.view.recap.*;

/** Never assembles a private projection against a different public revision. */
public final class MatchSnapshots {
    private PublicMatchView shared;
    private PrivatePlayerView own;
    private final java.util.Set<UUID> ended = new java.util.HashSet<>();

    public PlayerGameView receive(PublicMatchView snapshot) {
        if (ended.contains(snapshot.matchId())) return null;
        if (shared != null && shared.matchId().equals(snapshot.matchId()) && shared.revision() >= snapshot.revision()) return null;
        if (shared != null && !shared.matchId().equals(snapshot.matchId())) {
            ended.add(shared.matchId());
            own = null;
        }
        shared = snapshot;
        return assemble();
    }

    public PlayerGameView receive(PrivatePlayerView snapshot, UUID viewerId) {
        if (ended.contains(snapshot.matchId()) || !viewerId.equals(snapshot.viewerId())) return null;
        if (shared != null && !shared.matchId().equals(snapshot.matchId())) return null;
        if (own != null && own.matchId().equals(snapshot.matchId()) && own.revision() >= snapshot.revision()) return null;
        own = snapshot;
        return assemble();
    }

    public PlayerGameView receive(MatchClockView clock) {
        if (ended.contains(clock.matchId())) return null;
        var next = clock.applyTo(shared);
        if (next == shared) return null;
        shared = next;
        return assemble();
    }

    public net.methanium.veiled.network.history.HistoryHead[] historyHeads() {
        return new net.methanium.veiled.network.history.HistoryHead[] {
            own.knowledgeHead(), shared.actionsHead(), shared.declarationsHead()
        };
    }

    private PlayerGameView assemble() {
        return shared != null && own != null && shared.matchId().equals(own.matchId())
            && shared.revision() == own.publicRevision() && own.sampledTick() >= shared.sampledTick()
            ? own.combine(shared) : null;
    }

    public void end(UUID matchId) {
        ended.add(matchId);
        if (shared != null && shared.matchId().equals(matchId)) shared = null;
        if (own != null && own.matchId().equals(matchId)) own = null;
    }

    public void clear() { shared = null; own = null; ended.clear(); }
}
