package net.methanium.veiled.server.lobby.bootstrap;

import net.methanium.veiled.server.lobby.LobbyRelease;

import java.util.Objects;

public record InstalledLobby(PrimaryLobbyReceipt receipt, LobbyRelease release, VerifiedLobbyBundle assets) {
    public InstalledLobby {
        Objects.requireNonNull(receipt);
        Objects.requireNonNull(release);
        Objects.requireNonNull(assets);
        assets.requireMatches(receipt, release);
    }
}
