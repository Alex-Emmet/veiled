package net.methanium.veiled.hosting.protocol.session;

import java.util.Objects;
import java.util.UUID;

public record HostedSessionId(UUID value) {
    public HostedSessionId { Objects.requireNonNull(value); }
}
