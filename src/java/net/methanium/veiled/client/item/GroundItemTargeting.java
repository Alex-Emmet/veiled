package net.methanium.veiled.client.item;

import java.util.UUID;

import net.fabricmc.fabric.api.client.event.lifecycle.v1.ClientTickEvents;
import net.methanium.veiled.client.CameraViewfinderState;
import net.methanium.veiled.client.ClientAudienceState;
import net.methanium.veiled.client.ClientGameState;
import net.methanium.veiled.game.MatchPhase;
import net.methanium.veiled.item.VeiledItems;
import net.minecraft.client.Minecraft;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.item.ItemEntity;
import net.minecraft.world.entity.ai.attributes.Attributes;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.ClipContext;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.Vec3;

public final class GroundItemTargeting {
    private static final double SELECTION_MARGIN = 0.25;
    private static GroundItemTarget target;
    private static Object levelIdentity;

    public record GroundItemTarget(int entityId, UUID entityUuid, UUID itemId, long revision,
            Vec3 labelPosition, ItemStack stack) {}

    private GroundItemTargeting() {}

    public static void register() {
        ClientTickEvents.END_CLIENT_TICK.register(client -> {
            if (client.level != levelIdentity) {
                levelIdentity = client.level;
                clear();
            }
            target = findNow(client);
        });
    }

    public static GroundItemTarget currentTarget() { return target; }
    public static void clear() { target = null; }

    public static GroundItemTarget findNow(Minecraft client) {
        var view = ClientGameState.view();
        if (client.player == null || client.level == null || client.gui.screen() != null || view == null
                || view.phase() != MatchPhase.FREE_DAY || ClientAudienceState.observing()
                || CameraViewfinderState.isAiming()) return null;
        boolean alive = view.players().stream().anyMatch(player -> player.id().equals(view.selfId()) && player.alive());
        if (!alive) return null;
        var player = client.player;
        double reach = player.getAttributeValue(Attributes.ENTITY_INTERACTION_RANGE);
        Vec3 start = player.getEyePosition();
        Vec3 end = start.add(player.getViewVector(1.0F).scale(reach));
        end = client.level.clip(new ClipContext(start, end, ClipContext.Block.COLLIDER,
            ClipContext.Fluid.NONE, player)).getLocation();
        AABB search = new AABB(start, end).inflate(SELECTION_MARGIN);
        ItemEntity closest = null;
        double nearest = start.distanceToSqr(end);
        for (ItemEntity entity : client.level.getEntitiesOfClass(ItemEntity.class, search, Entity::isAlive)) {
            var hit = entity.getBoundingBox().inflate(SELECTION_MARGIN).clip(start, end);
            if (hit.isEmpty()) continue;
            double distance = start.distanceToSqr(hit.get());
            if (distance >= nearest) continue;
            nearest = distance;
            closest = entity;
        }
        return closest == null ? null : fromEntity(closest);
    }

    private static GroundItemTarget fromEntity(ItemEntity entity) {
        ItemStack stack = entity.getItem().copy();
        String identity = stack.get(VeiledItems.ITEM_INSTANCE);
        UUID itemId = null;
        long revision = -1;
        if (identity != null) {
            try {
                itemId = UUID.fromString(identity);
                Long value = stack.get(VeiledItems.ITEM_REVISION);
                if (value == null) return null;
                revision = value;
            } catch (IllegalArgumentException malformed) {
                return null;
            }
        } else if (VeiledItems.kind(stack.getItem()) != null) {
            return null;
        }
        return new GroundItemTarget(entity.getId(), entity.getUUID(), itemId, revision,
            new Vec3(entity.getX(), entity.getBoundingBox().maxY + 0.25, entity.getZ()), stack);
    }
}
