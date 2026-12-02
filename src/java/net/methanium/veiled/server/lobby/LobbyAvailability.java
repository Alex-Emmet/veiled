package net.methanium.veiled.server.lobby;

import java.util.Objects;

public record LobbyAvailability(Destination destination, LobbyStatus status) {
    public enum Destination { FALLBACK, PUBLIC_LOBBY, RECOVERY, UNAVAILABLE }

    public LobbyAvailability {
        Objects.requireNonNull(destination);
        Objects.requireNonNull(status);
    }

    public long generation() { return status.generation(); }

    public boolean normalArrivalAvailable() {
        return destination == Destination.FALLBACK || destination == Destination.PUBLIC_LOBBY;
    }
}
