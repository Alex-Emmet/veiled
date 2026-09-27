package net.methanium.veiled.command;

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
        return manager != null && manager.commandVisibility().waitingOperational();
    }

    static boolean adminCanConfigure(CommandSourceStack source) {
        if (!VeiledPermissions.canAdminister(source)) return false;

        var manager = ServerRuntime.find(source.getServer());
        if (manager == null) return false;

        return manager.commandVisibility().waitingOperational();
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

    static boolean adminCanUndoEditor(CommandSourceStack source) {
        ServerPlayer player = player(source);
        if (player == null || !VeiledPermissions.canAdminister(source)) return false;
        var manager = ServerRuntime.find(source.getServer());
        if (manager == null || !manager.administrationAvailability(player.getUUID()).canUseEditor()) return false;
        var status = manager.mapAdmin().status(player.getUUID());
        return status != null && status.canUndo();
    }

    static boolean adminCanRedoEditor(CommandSourceStack source) {
        ServerPlayer player = player(source);
        if (player == null || !VeiledPermissions.canAdminister(source)) return false;
        var manager = ServerRuntime.find(source.getServer());
        if (manager == null) return false;
        var status = manager.mapAdmin().status(player.getUUID());
        return status != null && status.canRedo()
            && manager.administrationAvailability(player.getUUID()).canUseEditor();
    }

    static boolean adminHasPendingCleanup(CommandSourceStack source) {
        if (!VeiledPermissions.canAdminister(source)) return false;
        var manager = ServerRuntime.find(source.getServer());
        return manager != null && manager.commandVisibility().pendingCleanup();
    }

    static boolean adminCanCleanupMapRuntimes(CommandSourceStack source) {
        var manager = ServerRuntime.find(source.getServer());
        return VeiledPermissions.canAdminister(source) && manager != null
            && manager.commandVisibility().canCleanupMapRuntimes();
    }

    static boolean adminCanMigrateMapWorld(CommandSourceStack source) {
        if (!VeiledPermissions.canAdminister(source) || !(source.getEntity() instanceof ServerPlayer)) return false;
        var manager = ServerRuntime.find(source.getServer());
        return manager != null && manager.commandVisibility().canMigrateMapWorld();
    }

    static boolean adminCanForceNight(CommandSourceStack source) {
        if (!VeiledPermissions.canAdminister(source)) return false;
        var manager = ServerRuntime.find(source.getServer());
        return manager != null && manager.commandVisibility().canForceNight();
    }

    static boolean adminCanEnableRole(CommandSourceStack source) {
        var manager = ServerRuntime.find(source.getServer());
        return VeiledPermissions.canAdminister(source) && manager != null
            && manager.commandVisibility().canEnableRole();
    }

    static boolean adminCanDisableRole(CommandSourceStack source) {
        var manager = ServerRuntime.find(source.getServer());
        return VeiledPermissions.canAdminister(source) && manager != null
            && manager.commandVisibility().canDisableRole();
    }

    static boolean adminCanClearConfig(CommandSourceStack source) {
        var manager = ServerRuntime.find(source.getServer());
        return VeiledPermissions.canAdminister(source) && manager != null
            && manager.commandVisibility().canClearConfig();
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
        return manager != null && manager.commandVisibility().canStart();
    }

    static boolean adminCanStop(CommandSourceStack source) {
        if (!VeiledPermissions.canAdminister(source)) return false;
        var manager = ServerRuntime.find(source.getServer());
        return manager != null && manager.commandVisibility().canStop();
    }

    private static ServerPlayer player(CommandSourceStack source) {
        return source.getEntity() instanceof ServerPlayer player ? player : null;
    }
}
