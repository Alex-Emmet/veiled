package net.methanium.veiled.server.lobby.content;

import net.methanium.veiled.infrastructure.world.runtime.Minecraft263PrimaryLobbyAdapter;
import net.methanium.veiled.server.lobby.PrimaryLobbyHostContract;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.packs.resources.ResourceManager;

public record LobbyHostSnapshot(PrimaryLobbyHostContract contract, HostContentSnapshot content, ResourceManager resources) {
    public static LobbyHostSnapshot capture(MinecraftServer server) {
        return capture(server, Minecraft263PrimaryLobbyAdapter.captureHostContract(server));
    }

    public static LobbyHostSnapshot captureForSealing(MinecraftServer server) {
        return capture(server, Minecraft263PrimaryLobbyAdapter.releaseTargetContract());
    }

    private static LobbyHostSnapshot capture(MinecraftServer server, PrimaryLobbyHostContract contract) {
        return new LobbyHostSnapshot(contract, HostContentSnapshot.capture(server), server.getResourceManager());
    }

    public void requireCurrent(MinecraftServer server) {
        requireUnchangedResources(server);
        if (!contract.equals(Minecraft263PrimaryLobbyAdapter.captureHostContract(server))) {
            throw new IllegalStateException("Primary lobby host changed during release verification");
        }
    }

    public void requireUnchangedResources(MinecraftServer server) {
        if (resources != server.getResourceManager()) {
            throw new IllegalStateException("Primary lobby host changed during release verification");
        }
    }
}
