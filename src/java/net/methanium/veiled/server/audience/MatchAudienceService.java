package net.methanium.veiled.server.audience;

import java.util.Collection;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;

/** Server-thread-owned membership, separate from the authoritative participant roster. */
public final class MatchAudienceService {
    private final Map<UUID, ObserverEntry> entries = new HashMap<>();

    public Optional<ObserverEntry> find(UUID id) { return Optional.ofNullable(entries.get(id)); }
    public boolean observing(UUID id) { return entries.containsKey(id); }
    public boolean ordinaryObserver(UUID id) { return find(id).map(e -> !e.administrative()).orElse(false); }
    public boolean adminObserver(UUID id) { return find(id).map(ObserverEntry::administrative).orElse(false); }
    public Collection<ObserverEntry> entries() { return List.copyOf(entries.values()); }
    public void register(ObserverEntry entry) { entries.put(entry.playerId(), entry); }
    public void remove(UUID id) { entries.remove(id); }
}
