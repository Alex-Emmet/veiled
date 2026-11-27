package net.methanium.veiled.infrastructure.acoustic.runtime;

import java.util.Set;
import java.util.UUID;

public record AcousticDeviceAudience(Set<UUID> speakers, Set<UUID> listeners) {
    public AcousticDeviceAudience {
        speakers = Set.copyOf(speakers);
        listeners = Set.copyOf(listeners);
    }
}
