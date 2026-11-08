package net.methanium.veiled.command;

import net.methanium.veiled.server.ServerRuntime;
import net.methanium.veiled.server.AdministrationAvailability;
import net.methanium.veiled.server.VeiledPermissions;
import net.minecraft.commands.CommandSourceStack;
import net.minecraft.server.level.ServerPlayer;

public final class CommandAccess {
    private CommandAccess() {}

    public static boolean administrator(CommandSourceStack source) {
        return VeiledPermissions.canAdminister(source);
    }

    public static boolean player(CommandSourceStack source) {
        return source.getEntity() instanceof ServerPlayer
            && ServerRuntime.find(source.getServer()) != null;
    }

    public static boolean administratorPlayer(CommandSourceStack source) {
        return administrator(source) && source.getEntity() instanceof ServerPlayer;
    }

    private static AdministrationAvailability availability(CommandSourceStack source) {
        var manager = ServerRuntime.find(source.getServer());
        if (manager == null) return null;
        var player = source.getPlayer();
        return manager.administrationAvailability(player == null ? null : player.getUUID());
    }

    private static boolean allowed(CommandSourceStack source, boolean playerOnly,
            java.util.function.Predicate<AdministrationAvailability> capability) {
        if (!(playerOnly ? administratorPlayer(source) : administrator(source))) return false;
        var availability = availability(source);
        return availability != null && capability.test(availability);
    }

    public static boolean canStartMatch(CommandSourceStack source) {
        var available = availability(source);
        return canConfigureWaiting(source) && available != null && available.canStartMatch();
    }

    public static boolean canStopMatch(CommandSourceStack source) {
        return allowed(source, false, AdministrationAvailability::canStopMatch);
    }

    public static boolean canOpenEditor(CommandSourceStack source) {
        return allowed(source, true, AdministrationAvailability::canOpenEditor);
    }

    public static boolean canModifyEditor(CommandSourceStack source) {
        return allowed(source, true, AdministrationAvailability::canModifyEditor);
    }

    public static boolean canInspectEditor(CommandSourceStack source) {
        return allowed(source, true, AdministrationAvailability::canInspectEditor);
    }

    public static boolean canCancelEditor(CommandSourceStack source) {
        return allowed(source, true, AdministrationAvailability::canCancelEditor);
    }

    public static boolean canOpenPreview(CommandSourceStack source) {
        return allowed(source, true, AdministrationAvailability::canOpenPreview);
    }

    public static boolean canExitPreview(CommandSourceStack source) {
        return allowed(source, true, AdministrationAvailability::canExitPreview);
    }

    public static boolean canConfigureWaiting(CommandSourceStack source) {
        return net.methanium.veiled.server.SetupAuthority.mayConfigure(source);
    }

    public static boolean canConfigureWaitingPlayer(CommandSourceStack source) {
        return source.getEntity() instanceof ServerPlayer && canConfigureWaiting(source);
    }

    public static boolean canRetryCleanup(CommandSourceStack source) {
        return allowed(source, false, AdministrationAvailability::pendingCleanup);
    }

    public static boolean canForceNightProgress(CommandSourceStack source) {
        if (!administrator(source)) return false;
        var manager = ServerRuntime.find(source.getServer());
        return manager != null && manager.canForceNightProgress();
    }

    public static boolean canReloadMaps(CommandSourceStack source) {
        if (!administrator(source)) return false;
        var manager = ServerRuntime.find(source.getServer());
        return manager != null && manager.canReloadMaps();
    }

    public static boolean canDeleteMap(CommandSourceStack source) {
        if (!administrator(source)) return false;
        var manager = ServerRuntime.find(source.getServer());
        return manager != null && manager.canDeleteMapNow();
    }
}
