package net.methanium.veiled.server.lobby;

import java.util.UUID;
import net.methanium.veiled.infrastructure.world.worker.WorldIoExecutor;
import net.methanium.veiled.server.lobby.bootstrap.PrimaryLobbyInstaller;
import net.methanium.veiled.server.lobby.bootstrap.StableLobbyWriteIntent;

interface StableInstallationPort {
    UUID installationId();

    StableLobbyWriteIntent accept(LobbyHealthCheckpoint checkpoint, long generation);

    WorldIoExecutor.Submission<PrimaryLobbyInstaller.StablePromotion> submit(StableLobbyWriteIntent intent);
}
