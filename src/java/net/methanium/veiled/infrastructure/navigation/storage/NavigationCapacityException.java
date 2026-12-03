package net.methanium.veiled.infrastructure.navigation.storage;

import java.io.IOException;

public final class NavigationCapacityException extends IOException {
    public enum Reason { BUSY, EXCEEDS_LIMIT }

    private final Reason reason;

    public NavigationCapacityException(Reason reason) {
        super(switch (reason) {
            case BUSY -> "Navigation storage is busy";
            case EXCEEDS_LIMIT -> "Navigation exceeds the encoded storage limit";
        });
        this.reason = reason;
    }

    public Reason reason() { return reason; }
}
