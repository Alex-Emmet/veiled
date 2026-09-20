package net.methanium.veiled.server;

import java.util.Set;

import net.methanium.veiled.map.PositionRegion;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.phys.Vec3;
import net.minecraft.world.item.ItemStack;
import net.methanium.veiled.item.VeiledItems;

public final class MinecraftPlayerAdapter {
    private MinecraftPlayerAdapter() {}

    public static void pullToward(
        ServerPlayer player,
        PositionRegion region,
        double strength
    ) {
        Vec3 target =
            new Vec3(
                region.x(),
                region.y(),
                region.z()
            );

        Vec3 delta =
            target.subtract(
                player.position()
            );

        if (delta.lengthSqr() == 0) {
            return;
        }

        player.setDeltaMovement(
            delta.normalize()
                .scale(strength)
        );
    }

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

    public static void clearVeiledControlItems(ServerPlayer player) {
        for (int slot = 0; slot < player.getInventory().getContainerSize(); slot++) {
            ItemStack stack = player.getInventory().getItem(slot);
            if (VeiledItems.isControlItem(stack)) {
                player.getInventory().setItem(slot, ItemStack.EMPTY);
            }
        }
    }
}
