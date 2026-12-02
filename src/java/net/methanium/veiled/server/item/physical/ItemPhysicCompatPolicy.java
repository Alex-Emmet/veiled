package net.methanium.veiled.server.item.physical;

import net.methanium.veiled.server.item.*;

import net.methanium.veiled.server.ServerRuntime;
import net.minecraft.server.level.ServerPlayer;

public final class ItemPhysicCompatPolicy {
    private ItemPhysicCompatPolicy() {}

    public static boolean blocksExternalTransfer(ServerPlayer player) {
        var manager = ServerRuntime.find(player.level().getServer());
        return manager != null && manager.isActiveMatchLevel(player.level());
    }
}
