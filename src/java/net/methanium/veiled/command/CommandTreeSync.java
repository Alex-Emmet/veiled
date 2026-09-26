package net.methanium.veiled.command;

import net.methanium.veiled.server.VeiledPermissions;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerPlayer;

public final class CommandTreeSync {
    private final MinecraftServer server;

    public CommandTreeSync(MinecraftServer server) {
        this.server = server;
    }

    public void refresh(ServerPlayer player) {
        server.getCommands().sendCommands(player);
    }

    public void refreshAdministrators() {
        for (ServerPlayer player : server.getPlayerList().getPlayers()) {
            if (VeiledPermissions.canAdminister(player.createCommandSourceStack())) refresh(player);
        }
    }

    public void refreshAll() {
        for (ServerPlayer player : server.getPlayerList().getPlayers()) refresh(player);
    }
}
