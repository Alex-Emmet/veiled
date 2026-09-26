package net.methanium.veiled.command;

import java.util.UUID;

import net.methanium.veiled.server.ServerRuntime;
import net.methanium.veiled.server.VeiledPermissions;
import net.minecraft.commands.CommandSourceStack;
import net.minecraft.server.level.ServerPlayer;

final class CommandAvailability {
    private CommandAvailability() {}

    static boolean playerCanConfigure(CommandSourceStack source) {
        ServerPlayer player = player(source);
        if (player == null) return false;

        var manager = ServerRuntime.find(source.getServer());
        return manager != null
            && manager.administrationAvailability(player.getUUID()).canConfigureWaiting();
    }

    static boolean adminCanConfigure(CommandSourceStack source) {
        if (!VeiledPermissions.canAdminister(source)) return false;

        var manager = ServerRuntime.find(source.getServer());
        if (manager == null) return false;

        UUID administrator = source.getEntity() instanceof ServerPlayer player
            ? player.getUUID()
            : null;
        return manager.administrationAvailability(administrator).canConfigureWaiting();
    }

    static boolean adminCanOpenEditor(CommandSourceStack source) {
        ServerPlayer player = player(source);
        if (player == null || !VeiledPermissions.canAdminister(source)) return false;

        var manager = ServerRuntime.find(source.getServer());
        return manager != null
            && manager.administrationAvailability(player.getUUID()).canOpenEditor();
    }

    static boolean adminCanUseEditor(CommandSourceStack source) {
        ServerPlayer player = player(source);
        if (player == null || !VeiledPermissions.canAdminister(source)) return false;

        var manager = ServerRuntime.find(source.getServer());
        return manager != null
            && manager.administrationAvailability(player.getUUID()).canUseEditor();
    }

    static boolean adminCanCancelEditor(CommandSourceStack source) {
        ServerPlayer player = player(source);
        if (player == null || !VeiledPermissions.canAdminister(source)) return false;

        var manager = ServerRuntime.find(source.getServer());
        return manager != null
            && manager.administrationAvailability(player.getUUID()).canCancelEditor();
    }

    static boolean adminCanStart(CommandSourceStack source) {
        if (!VeiledPermissions.canAdminister(source)) return false;
        var manager = ServerRuntime.find(source.getServer());
        return manager != null && manager.administrationAvailability(null).canStart();
    }

    static boolean adminCanStop(CommandSourceStack source) {
        if (!VeiledPermissions.canAdminister(source)) return false;
        var manager = ServerRuntime.find(source.getServer());
        return manager != null && manager.administrationAvailability(null).canStop();
    }

    private static ServerPlayer player(CommandSourceStack source) {
        return source.getEntity() instanceof ServerPlayer player ? player : null;
    }
}
