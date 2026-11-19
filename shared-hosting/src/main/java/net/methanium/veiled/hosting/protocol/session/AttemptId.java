package net.methanium.veiled.hosting.protocol.session;

import java.util.Objects;
import java.util.UUID;

public record AttemptId(UUID value) {
    public AttemptId { Objects.requireNonNull(value); }
}
