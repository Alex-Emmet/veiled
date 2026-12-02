package net.methanium.veiled.server.admin;

import net.methanium.veiled.server.runtime.*;

import net.methanium.veiled.server.ServerRuntime;
import net.methanium.veiled.server.runtime.VeiledPermissions;
import net.methanium.veiled.server.hosting.HostedServerContexts;
import net.minecraft.commands.CommandSourceStack;
import net.minecraft.server.level.ServerPlayer;

public final class AdminAuthority {
    private AdminAuthority() {}

    public static boolean mayManageNextAssignments(CommandSourceStack source) {
        var server = source.getServer();
        if (server == null || ServerRuntime.find(server) == null) return false;
        var hosted = HostedServerContexts.get(server);
        if (hosted == null) return VeiledPermissions.canAdminister(source);
        return source.getEntity() instanceof ServerPlayer player
            && server.getPlayerList().getPlayer(player.getUUID()) == player
            && hosted.owner().equals(player.getUUID());
    }
}
