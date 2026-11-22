package net.methanium.veiled.server.lobby;

import java.util.Objects;

final class LobbyPreparationTimeoutException extends RuntimeException {
    private final LobbyPreparationStage stage;

    LobbyPreparationTimeoutException(LobbyPreparationStage stage) {
        super("Lobby preparation timed out at " + stage);
        this.stage = Objects.requireNonNull(stage);
    }

    LobbyPreparationStage stage() { return stage; }
}
