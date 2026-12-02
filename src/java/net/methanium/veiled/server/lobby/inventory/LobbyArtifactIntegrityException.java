package net.methanium.veiled.server.lobby.inventory;

import java.io.IOException;

public final class LobbyArtifactIntegrityException extends IOException {
    public LobbyArtifactIntegrityException(String message) {
        super(message);
    }

    public LobbyArtifactIntegrityException(String message, Throwable cause) {
        super(message, cause);
    }
}
