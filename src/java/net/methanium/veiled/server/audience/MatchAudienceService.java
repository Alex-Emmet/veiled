package net.methanium.veiled.server.audience;

import net.methanium.veiled.game.session.state.*;

import java.util.Collection;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;

/** Server-thread-owned membership, separate from the authoritative participant roster. */
public final class MatchAudienceService {
    private final Map<UUID, ObserverEntry> entries = new HashMap<>();
    private final Map<net.methanium.veiled.game.session.state.MatchId, java.util.Set<UUID>> recapAudience = new HashMap<>();

    public Optional<ObserverEntry> find(UUID id) { return Optional.ofNullable(entries.get(id)); }
    public boolean observing(UUID id) { return entries.containsKey(id); }
    public boolean ordinaryObserver(UUID id) { return find(id).map(e -> !e.administrative()).orElse(false); }
    public boolean adminObserver(UUID id) { return find(id).map(ObserverEntry::administrative).orElse(false); }
    public Collection<ObserverEntry> entries() { return List.copyOf(entries.values()); }
    public void register(ObserverEntry entry) { register(entry, true); }
    public void register(ObserverEntry entry, boolean recapEligible) {
        entries.put(entry.playerId(), entry);
        if (recapEligible) recapAudience.computeIfAbsent(entry.matchId(), ignored -> new java.util.HashSet<>()).add(entry.playerId());
    }
    public java.util.Set<UUID> recapAudience(net.methanium.veiled.game.session.state.MatchId match) {
        return java.util.Set.copyOf(recapAudience.getOrDefault(match, java.util.Set.of()));
    }
    public void forgetRecapAudience(net.methanium.veiled.game.session.state.MatchId match) { recapAudience.remove(match); }
    public void remove(UUID id) { entries.remove(id); }
}
