package net.methanium.veiled.server.runtime;

import net.methanium.veiled.server.*;

import com.mojang.authlib.GameProfile;

import net.minecraft.commands.CommandSourceStack;
import net.minecraft.commands.Commands;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerPlayer;

public final class VeiledPermissions {
    private VeiledPermissions() {}

    public static boolean canAdminister(CommandSourceStack source) {
        if (Commands.hasPermission(Commands.LEVEL_MODERATORS).test(source)) return true;

        MinecraftServer server = source.getServer();
        if (server == null || !server.isSingleplayer()) return false;

        ServerPlayer player = source.getPlayer();
        if (player == null) return false;

        GameProfile owner = server.getSingleplayerProfile();
        return owner != null && owner.equals(player.getGameProfile());
    }
}
