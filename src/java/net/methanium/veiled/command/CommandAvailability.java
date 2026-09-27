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
        return manager != null && manager.hasPendingCleanup();
    }

    static boolean adminCanCleanupMapRuntimes(CommandSourceStack source) {
        if (!adminCanConfigure(source)) return false;
        var manager = ServerRuntime.find(source.getServer());
        return manager != null && manager.hasDeferredMapCleanup();
    }

    static boolean adminCanMigrateMapWorld(CommandSourceStack source) {
        if (!adminCanConfigure(source) || !(source.getEntity() instanceof ServerPlayer)) return false;
        var manager = ServerRuntime.find(source.getServer());
        return manager != null && !manager.maps().legacyMaps().isEmpty();
    }

    static boolean adminCanForceNight(CommandSourceStack source) {
        if (!VeiledPermissions.canAdminister(source)) return false;
        var manager = ServerRuntime.find(source.getServer());
        return manager != null && manager.canForceNightProgress();
    }

    static boolean adminCanEnableRole(CommandSourceStack source) {
        return adminCanConfigure(source) && manager(source).hasRolesToEnable();
    }

    static boolean adminCanDisableRole(CommandSourceStack source) {
        return adminCanConfigure(source) && manager(source).hasRolesToDisable();
    }

    static boolean adminCanClearConfig(CommandSourceStack source) {
        return adminCanConfigure(source) && manager(source).hasGameOverrides();
    }

    private static net.methanium.veiled.server.GameManager manager(CommandSourceStack source) {
        return ServerRuntime.find(source.getServer());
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
