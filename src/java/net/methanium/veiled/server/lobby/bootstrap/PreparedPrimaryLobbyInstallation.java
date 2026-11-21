package net.methanium.veiled.server.lobby.bootstrap;

import net.methanium.veiled.server.lobby.LobbyRelease;

import java.util.Objects;

public record PreparedPrimaryLobbyInstallation(String selectedReleaseId, InstalledLobby candidate, String stemSourceId) {
    public PreparedPrimaryLobbyInstallation {
        Objects.requireNonNull(selectedReleaseId);
        Objects.requireNonNull(candidate);
        Objects.requireNonNull(stemSourceId);
    }

    public LobbyRelease release() {
        return candidate.release();
    }
}
