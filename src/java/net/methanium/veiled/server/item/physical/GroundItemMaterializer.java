package net.methanium.veiled.server.item.physical;

import net.methanium.veiled.server.item.*;

import java.util.UUID;

import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.item.ItemEntity;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.phys.Vec3;

public final class GroundItemMaterializer {
    public ItemEntity create(ServerLevel level, UUID entityId, Vec3 position, ItemStack stack) {
        ItemEntity entity = new ItemEntity(level, position.x, position.y, position.z, stack.copy());
        entity.setUUID(entityId);
        entity.setUnlimitedLifetime();
        entity.setPickUpDelay(0);
        return entity;
    }

    public boolean spawn(ServerLevel level, ItemEntity entity) {
        return !level.getBlockCollisions(entity, entity.getBoundingBox()).iterator().hasNext()
            && level.addFreshEntity(entity);
    }

    public Vec3 dropPosition(ServerPlayer player) {
        return new Vec3(player.getX(), player.getEyePosition().y - 0.3, player.getZ());
    }
}
