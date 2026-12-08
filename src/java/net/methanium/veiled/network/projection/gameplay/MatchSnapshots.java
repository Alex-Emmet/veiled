package net.methanium.veiled.network.projection.gameplay;

import java.util.UUID;
import net.methanium.veiled.network.view.gameplay.PlayerGameView;
import net.methanium.veiled.network.view.gameplay.participant.PrivatePlayerView;
import net.methanium.veiled.network.view.gameplay.publicview.MatchClockView;
import net.methanium.veiled.network.view.gameplay.publicview.PublicMatchView;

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
