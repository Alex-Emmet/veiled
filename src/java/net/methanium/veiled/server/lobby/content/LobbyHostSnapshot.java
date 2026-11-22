package net.methanium.veiled.server.lobby.content;

import net.methanium.veiled.infrastructure.world.runtime.Minecraft263PrimaryLobbyAdapter;
import net.methanium.veiled.server.lobby.PrimaryLobbyHostContract;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.packs.resources.ResourceManager;

public record LobbyHostSnapshot(PrimaryLobbyHostContract contract, HostContentSnapshot content, ResourceManager resources) {
    public static LobbyHostSnapshot capture(MinecraftServer server) {
        return new LobbyHostSnapshot(Minecraft263PrimaryLobbyAdapter.captureHostContract(server),
            HostContentSnapshot.capture(server), server.getResourceManager());
    }

    public void requireCurrent(MinecraftServer server) {
        if (resources != server.getResourceManager() || !contract.equals(Minecraft263PrimaryLobbyAdapter.captureHostContract(server))) {
            throw new IllegalStateException("Primary lobby host changed during release verification");
        }
    }
}
