package net.methanium.veiled.game.content.role.transition.policy;

import java.util.Objects;
import java.util.Set;

public record AcquisitionDescriptor(Set<Kind> kinds, Identity identity, AcquisitionPolicy<?> policy) {
    public enum Kind { ADMINISTRATIVE, NATURAL, APPARENT }
    public enum Identity { ACTUAL, DRUNK, MUMMER, LUNATIC }

    public AcquisitionDescriptor {
        kinds = Set.copyOf(kinds);
        Objects.requireNonNull(identity);
        Objects.requireNonNull(policy);
    }
}
