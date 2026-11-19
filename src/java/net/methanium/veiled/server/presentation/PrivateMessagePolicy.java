package net.methanium.veiled.server.presentation;

import net.methanium.veiled.server.runtime.*;

import net.methanium.veiled.server.*;

import java.util.Collection;
import net.minecraft.commands.CommandSourceStack;
import net.minecraft.server.level.ServerPlayer;

public final class PrivateMessagePolicy {
    private PrivateMessagePolicy() {}

    public static boolean allowed(CommandSourceStack source, Collection<ServerPlayer> receivers) {
        ServerPlayer sender = source.getPlayer();
        if (sender == null || VeiledPermissions.canAdminister(source)) return true;
        return receivers.stream()
            .filter(receiver -> !receiver.getUUID().equals(sender.getUUID()))
            .allMatch(receiver -> VeiledPermissions.canAdminister(receiver.createCommandSourceStack()));
    }
}
