package net.methanium.veiled.server.lobby;

import java.util.Objects;
import java.util.Optional;
import java.util.UUID;

final class LobbyHealthTracker {
    private final long requiredNanos;
    private UUID installation;
    private long generation;
    private PrimaryLobbyHostContract host;
    private Long healthySince;
    private boolean emitted;

    LobbyHealthTracker(long requiredNanos) {
        if (requiredNanos <= 0) throw new IllegalArgumentException("Positive lobby health interval required");
        this.requiredNanos = requiredNanos;
    }

    void begin(UUID installation, long generation, PrimaryLobbyHostContract host) {
        this.installation = Objects.requireNonNull(installation);
        this.generation = generation;
        this.host = Objects.requireNonNull(host);
        healthySince = null;
        emitted = false;
    }

    void retire() {
        installation = null;
        healthySince = null;
    }

    Optional<LobbyHealthCheckpoint> successfulTick(long now) {
        if (installation == null || emitted) return Optional.empty();
        if (healthySince == null) healthySince = now;
        long elapsed = now - healthySince;
        if (elapsed < requiredNanos) return Optional.empty();

        emitted = true;
        return Optional.of(new LobbyHealthCheckpoint(installation, generation, LobbyHealthCheckpoint.POLICY_REVISION,
            elapsed, requiredNanos, host));
    }
}
