package net.methanium.veiled.server.connection;

import net.methanium.veiled.server.*;

import java.util.*;

/** Server-thread loading tokens. The roster is fixed independently of connection state. */
public final class ClientReadinessTracker {
    public record Dependencies(Object connection, UUID contextId, long contextSequence, long boundaryRevision,
            Object portalIdentity) {
        public Dependencies {
            Objects.requireNonNull(connection);
            Objects.requireNonNull(contextId);
            Objects.requireNonNull(portalIdentity);
            if (contextSequence < 0 || boundaryRevision < 0)
                throw new IllegalArgumentException("Invalid readiness dependencies");
        }
    }

    private final UUID match;
    private final Set<UUID> roster;
    private final Map<UUID, Long> tokens = new HashMap<>();
    private final Set<UUID> acknowledged = new HashSet<>();
    private final Map<UUID, Dependencies> dependencies = new HashMap<>();
    private long sequence = java.util.concurrent.ThreadLocalRandom.current().nextLong();
    public ClientReadinessTracker(UUID match, Collection<UUID> roster) { this.match = match; this.roster = Set.copyOf(roster); }
    public Long token(UUID player) { return tokens.get(player); }
    public boolean acknowledged(UUID player) { return acknowledged.contains(player); }

    public boolean bind(UUID player, Dependencies next) {
        Objects.requireNonNull(next);
        if (!roster.contains(player)) throw new IllegalArgumentException("Player is outside startup roster");
        if (matches(player, next)) return false;
        forget(player);
        dependencies.put(player, next);
        return true;
    }

    public boolean matches(UUID player, Dependencies next) {
        Objects.requireNonNull(next);
        var previous = dependencies.get(player);
        return previous != null && previous.connection() == next.connection()
            && previous.contextId().equals(next.contextId()) && previous.contextSequence() == next.contextSequence()
            && previous.boundaryRevision() == next.boundaryRevision() && previous.portalIdentity().equals(next.portalIdentity());
    }

    public long request(UUID player) {
        if (!roster.contains(player)) throw new IllegalArgumentException("Player is outside startup roster");
        return tokens.computeIfAbsent(player, ignored -> ++sequence);
    }
    public void forget(UUID player) {
        tokens.remove(player);
        acknowledged.remove(player);
        dependencies.remove(player);
    }
    public boolean accept(UUID player, UUID match, long token, boolean initialized, boolean connected, boolean insideRuntime, boolean waiting) {
        if (!this.match.equals(match) || !roster.contains(player) || !initialized || !connected || !insideRuntime || !waiting
                || !Objects.equals(tokens.get(player), token)) return false;
        return acknowledged.add(player);
    }
}
