package net.methanium.veiled.server.lobby.bootstrap;

import java.util.UUID;
import net.methanium.veiled.server.lobby.LobbyHealthCheckpoint;

public final class StableLobbyWriteIntent {
    private final StableLobbyReceipt expected;
    private final StableLobbyReceipt candidate;

    StableLobbyWriteIntent(PrimaryLobbyReceipt installed, StableLobbyReceipt expected, LobbyHealthCheckpoint checkpoint) {
        if (!installed.installationId().equals(checkpoint.installationId())) {
            throw new IllegalArgumentException("Primary lobby checkpoint does not match its installation");
        }
        this.expected = expected;
        this.candidate = new StableLobbyReceipt(installed, UUID.randomUUID(), checkpoint.generation(),
            checkpoint.policyRevision(), checkpoint.requiredHealthyNanos(), checkpoint.hostValidation());
    }

    public UUID installationId() { return candidate.installation().installationId(); }
    StableLobbyReceipt expected() { return expected; }
    StableLobbyReceipt candidate() { return candidate; }
}
