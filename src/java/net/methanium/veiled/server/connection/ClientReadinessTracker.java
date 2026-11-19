package net.methanium.veiled.server.connection;

import net.methanium.veiled.server.*;

import java.util.*;

/** Server-thread loading tokens. The roster is fixed independently of connection state. */
public final class ClientReadinessTracker {
    private final UUID match;
    private final Set<UUID> roster;
    private final Map<UUID, Long> tokens = new HashMap<>();
    private final Set<UUID> acknowledged = new HashSet<>();
    private long sequence = java.util.concurrent.ThreadLocalRandom.current().nextLong();
    public ClientReadinessTracker(UUID match, Collection<UUID> roster) { this.match = match; this.roster = Set.copyOf(roster); }
    public Long token(UUID player) { return tokens.get(player); }
    public boolean acknowledged(UUID player) { return acknowledged.contains(player); }
    public long request(UUID player) {
        if (!roster.contains(player)) throw new IllegalArgumentException("Player is outside startup roster");
        return tokens.computeIfAbsent(player, ignored -> ++sequence);
    }
    public void forget(UUID player) { tokens.remove(player); acknowledged.remove(player); }
    public boolean accept(UUID player, UUID match, long token, boolean initialized, boolean connected, boolean insideRuntime, boolean waiting) {
        if (!this.match.equals(match) || !roster.contains(player) || !initialized || !connected || !insideRuntime || !waiting
                || !Objects.equals(tokens.get(player), token)) return false;
        return acknowledged.add(player);
    }
}
