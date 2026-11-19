package net.methanium.veiled.server.connection;

import net.methanium.veiled.server.*;

import net.methanium.veiled.map.model.position.PositionRegion;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import java.util.Set;

public final class MinecraftPlayerAdapter {
    private MinecraftPlayerAdapter() {}

    public static void teleport(
        ServerPlayer player,
        ServerLevel level,
        PositionRegion region
    ) {
        player.teleportTo(
            level,
            region.x(),
            region.y(),
            region.z(),
            Set.of(),
            region.yaw(),
            region.pitch(),
            true
        );
    }

}
