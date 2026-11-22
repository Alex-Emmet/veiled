package net.methanium.veiled.server.lobby.bootstrap;

import java.util.List;
import net.methanium.veiled.hosting.catalogue.release.MapCompatibility;
import net.methanium.veiled.server.lobby.LobbyHealthCheckpoint;
import net.methanium.veiled.server.lobby.PrimaryLobbyHostContract;

public final class StableLobbyIntentFixture {
    private StableLobbyIntentFixture() {}

    public static PrimaryLobbyHostContract hostContract() {
        return new PrimaryLobbyHostContract("minecraft263-primary-overworld-v1",
            new MapCompatibility("26.3", 9, 1, 1, "player", "build", "registries", List.of("minecraft:overworld")),
            "minecraft:overworld", -64, 384);
    }

    public static StableLobbyWriteIntent forInstallation(PrimaryLobbyReceipt receipt, LobbyHealthCheckpoint checkpoint) {
        return new StableLobbyWriteIntent(receipt, null, checkpoint);
    }
}
