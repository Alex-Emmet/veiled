package net.methanium.veiled.server.lobby;

import java.util.Optional;
import net.methanium.veiled.infrastructure.world.WorldLocation;

public interface LobbyDestinationProvider {
    WorldLocation currentDestination();
    WorldLocation recoveryLocation();
    Optional<PublicLobbyRuntime> readyLobby();
}
