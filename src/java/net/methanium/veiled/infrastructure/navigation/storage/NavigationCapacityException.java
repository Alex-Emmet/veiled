package net.methanium.veiled.infrastructure.navigation.storage;

import java.io.IOException;

public final class NavigationCapacityException extends IOException {
    public enum Reason { BUSY, EXCEEDS_LIMIT }

    private final Reason reason;

    NavigationCapacityException(Reason reason, String message) {
        super(message);
        this.reason = java.util.Objects.requireNonNull(reason);
    }

    public Reason reason() { return reason; }
}
