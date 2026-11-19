package net.methanium.veiled.server.setup;

import net.methanium.veiled.server.runtime.*;

import net.methanium.veiled.server.*;

import net.methanium.veiled.server.hosting.HostedServerContexts;
import net.minecraft.commands.CommandSourceStack;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerPlayer;

public final class SetupAuthority {
    private SetupAuthority() {}

    public static boolean mayEdit(MinecraftServer server, ServerPlayer actor, boolean waitingOperational) {
        if (actor == null || !waitingOperational || server.getPlayerList().getPlayer(actor.getUUID()) != actor) return false;
        var hosted = HostedServerContexts.get(server);
        return hosted == null ? VeiledPermissions.canAdminister(actor.createCommandSourceStack())
            : hosted.owner().equals(actor.getUUID());
    }

    public static boolean mayConfigure(CommandSourceStack source) {
        var manager = ServerRuntime.find(source.getServer());
        if (manager == null || !manager.isWaitingOperational()) return false;
        if (source.getEntity() instanceof ServerPlayer actor) return mayEdit(source.getServer(), actor, true);
        // Private bootstrap is an internal operation, not console or delegated command authority.
        return HostedServerContexts.get(source.getServer()) == null && VeiledPermissions.canAdminister(source);
    }
}
