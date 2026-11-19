package net.methanium.veiled.hosting.protocol.session;

import java.util.Objects;

public record SessionKey(HostedSessionId id, long generation) {
    public SessionKey {
        Objects.requireNonNull(id);
        if (generation < 0) throw new IllegalArgumentException("Invalid generation");
    }
}
