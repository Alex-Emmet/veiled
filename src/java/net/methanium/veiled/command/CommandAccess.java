package net.methanium.veiled.command;

import net.methanium.veiled.server.ServerRuntime;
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
}
