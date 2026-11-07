package net.methanium.veiled.hosting.protocol;

import java.util.Objects;
import java.util.UUID;

public record PeerId(UUID value) {
    public PeerId { Objects.requireNonNull(value); }
}
