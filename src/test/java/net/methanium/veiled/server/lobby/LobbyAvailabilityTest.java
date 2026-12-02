package net.methanium.veiled.server.lobby;

import static org.junit.jupiter.api.Assertions.*;

import net.methanium.veiled.server.lobby.LobbyAvailability.Destination;
import net.methanium.veiled.server.lobby.LobbyStatus.Lifecycle;
import org.junit.jupiter.api.Test;

final class LobbyAvailabilityTest {
    @Test void onlyNormalDestinationsAdvertiseArrival() {
        assertTrue(available(Destination.FALLBACK, Lifecycle.DISABLED));
        assertTrue(available(Destination.PUBLIC_LOBBY, Lifecycle.READY));
        assertFalse(available(Destination.RECOVERY, Lifecycle.PREPARING));
        assertFalse(available(Destination.RECOVERY, Lifecycle.RETRY_WAIT));
        assertFalse(available(Destination.RECOVERY, Lifecycle.RECOVERY_REQUIRED));
        assertFalse(available(Destination.UNAVAILABLE, Lifecycle.STOPPING));
    }

    private static boolean available(Destination destination, Lifecycle lifecycle) {
        return new LobbyAvailability(destination, new LobbyStatus(lifecycle, null, null, null,
            PublicLobbyCoordinator.Stability.NOT_OBSERVED, null, 0))
            .normalArrivalAvailable();
    }
}
