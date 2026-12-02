package net.methanium.veiled.server.match;

import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.UUID;
import java.util.function.Function;
import net.methanium.veiled.Veiled;
import net.methanium.veiled.game.items.item.model.DeliveryTarget;
import net.methanium.veiled.game.items.item.model.ItemLocation;
import net.methanium.veiled.game.items.item.model.MatchItem;
import net.methanium.veiled.game.session.random.TickMath;
import net.methanium.veiled.game.session.state.GameSession;
import net.methanium.veiled.item.VeiledItems;
import net.methanium.veiled.map.model.position.PositionRegion;
import net.methanium.veiled.server.item.ItemStackAdapter;
import net.methanium.veiled.server.item.inventory.VeiledInventoryPolicy;
import net.methanium.veiled.server.item.physical.GroundItemMaterializer;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.util.Mth;
import net.minecraft.world.entity.item.ItemEntity;
import net.minecraft.world.entity.player.Inventory;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.phys.Vec3;

final class MatchItemDelivery {
    private final ServerLevel level;
    private final Function<UUID, ServerPlayer> players;
    private final ItemStackAdapter itemStacks = new ItemStackAdapter();
    private final GroundItemMaterializer groundItems = new GroundItemMaterializer();
    private final Map<PositionRegion, List<BlockPos>> deliveryFloors = new HashMap<>();
    private long nextPreparationAttempt;

    MatchItemDelivery(ServerLevel level, Function<UUID, ServerPlayer> players) {
        this.level = level;
        this.players = players;
    }

    void tick(GameSession session, long serverTick) {
        retryShopPreparation(session, serverTick);
        retryMaterializationAcknowledgements(session);
        retryItemDeliveries(session);
    }

    private void retryItemDeliveries(GameSession session) {
        if (session.paused() || session.itemSystems().closing() || session.itemSystems().preparingMorning()) return;
        long now = session.currentTick();
        var budget = session.itemSystems().allowanceForTick(now);
        for (int attempt = 0; attempt < 8 && budget.trySpend(); attempt++) {
            var item = session.items().pollDelivery(now);
            if (item == null) return;
            try {
                deliverMatchItem(session, item);
            } finally {
                session.items().retryDelivery(item, TickMath.deadline(now, 20));
            }
        }
    }

    private void retryMaterializationAcknowledgements(GameSession session) {
        if (session.paused() || session.itemSystems().closing()) return;
        var budget = session.itemSystems().allowanceForTick(session.currentTick());
        var visited = new HashSet<UUID>();
        for (int attempt = 0; attempt < 4 && budget.trySpend(); attempt++) {
            UUID itemId = session.itemSystems().fulfillment().pollMaterialization();
            if (itemId == null || !visited.add(itemId)) return;
            MatchItem current = session.items().require(itemId);
            if (!current.matchId().equals(session.matchId().value())) continue;
            ItemStack represented = null;
            if (current.location() instanceof ItemLocation.Held held) {
                ServerPlayer recipient = players.apply(held.playerId());
                if (recipient != null) represented = recipient.getInventory().getItem(held.slot());
            } else if (current.location() instanceof ItemLocation.Ground ground) {
                var entity = level.getEntity(ground.entityId());
                if (entity instanceof ItemEntity dropped) represented = dropped.getItem();
            }
            if (represented != null
                    && current.id().toString().equals(represented.get(VeiledItems.ITEM_INSTANCE))
                    && Objects.equals(current.revision(), represented.get(VeiledItems.ITEM_REVISION))) {
                session.itemSystems().onItemMaterialized(current);
            }
        }
    }

    private void retryShopPreparation(GameSession session, long serverTick) {
        if (session.paused() || session.itemSystems().closing()) return;
        if (serverTick < nextPreparationAttempt) return;
        nextPreparationAttempt = serverTick + 20;
        try {
            session.itemSystems().retryShopPreparation(session.currentTick());
        } catch (RuntimeException failure) {
            Veiled.LOGGER.error("Shop order preparation retry failed for match {}",
                session.matchId().value(), failure);
        }
    }

    private void deliverMatchItem(GameSession session, MatchItem item) {
        if (session.paused() || session.itemSystems().closing()) return;
        if (!session.items().require(item.id()).equals(item)) return;
        if (!(item.location() instanceof ItemLocation.Delivery delivery)) return;
        ServerPlayer recipient = players.apply(delivery.recipientId());
        if (recipient != null) {
            int representedSlot = findItemSlot(recipient, item.id());
            if (representedSlot >= 0) {
                deliverToSlot(session, item, recipient, representedSlot);
                return;
            }
        }
        int inventorySlot = recipient == null ? -1 : findDeliverySlot(recipient, delivery);
        if (inventorySlot >= 0) {
            deliverToSlot(session, item, recipient, inventorySlot);
            return;
        }
        if (delivery.target() instanceof DeliveryTarget.AtPlayer) {
            if (recipient != null) dropAt(session, item,
                new Vec3(recipient.getX(), recipient.getY(), recipient.getZ()));
            return;
        }
        var gamePlayer = session.findPlayer(delivery.recipientId());
        if (gamePlayer == null) return;
        var house = session.slot(gamePlayer).house();
        var safe = findSafeHouseFloor(house);
        if (safe == null) return;
        dropAt(session, item, new Vec3(safe.getX() + 0.5, safe.getY(), safe.getZ() + 0.5));
    }

    private void deliverToSlot(GameSession session, MatchItem item, ServerPlayer recipient, int slot) {
        session.itemSystems().retainMaterialization(item);
        MatchItem moved = session.items().moveFromSystem(item.id(),
            new ItemLocation.Held(recipient.getUUID(), slot), session.currentTick());
        recipient.getInventory().setItem(slot, itemStacks.create(moved));
        recipient.getInventory().setChanged();
        session.itemSystems().onItemMaterialized(moved);
    }

    private int findItemSlot(ServerPlayer player, UUID itemId) {
        var inventory = player.getInventory();
        for (int slot = 0; slot < inventory.getContainerSize(); slot++) {
            if (!VeiledInventoryPolicy.allowedSlot(slot)) continue;
            var representedId = inventory.getItem(slot).get(VeiledItems.ITEM_INSTANCE);
            if (itemId.toString().equals(representedId)) return slot;
        }
        return -1;
    }

    private int findDeliverySlot(ServerPlayer player, ItemLocation.Delivery delivery) {
        if (delivery.target() instanceof DeliveryTarget.ReservedSlot reserved) {
            var inventory = player.getInventory();
            return inventory.getItem(reserved.slot()).isEmpty() ? reserved.slot() : -1;
        }
        return findHotbarOrOffhandSlot(player);
    }

    private void dropAt(GameSession session, MatchItem item, Vec3 position) {
        session.itemSystems().retainMaterialization(item);
        UUID entityId = deliveryEntityId(item.id());
        var entity = level.getEntity(entityId);
        if (!(entity instanceof ItemEntity)) {
            entity = groundItems.create(level, entityId, position, itemStacks.create(item));
            if (!groundItems.spawn(level, (ItemEntity) entity)) return;
        }
        MatchItem moved = session.items().moveFromSystem(item.id(), new ItemLocation.Ground(entityId), session.currentTick());
        ((ItemEntity) entity).setItem(itemStacks.create(moved));
        session.itemSystems().onItemMaterialized(moved);
    }

    private static UUID deliveryEntityId(UUID itemId) {
        return UUID.nameUUIDFromBytes(("veiled:delivery:" + itemId)
            .getBytes(StandardCharsets.UTF_8));
    }

    private int findHotbarOrOffhandSlot(ServerPlayer player) {
        var inventory = player.getInventory();
        for (int slot = 0; slot < 9; slot++) {
            if (!inventory.getItem(slot).isEmpty()) continue;
            return slot;
        }
        int offhand = Inventory.SLOT_OFFHAND;
        if (inventory.getItem(offhand).isEmpty()) {
            return offhand;
        }
        return -1;
    }

    private BlockPos findSafeHouseFloor(PositionRegion house) {
        for (var floor : deliveryFloors.computeIfAbsent(house, MatchItemDelivery::deliveryFloorCandidates)) {
            if (!level.hasChunk(floor.getX() >> 4, floor.getZ() >> 4)) continue;
            var above = floor.above();
            var second = above.above();
            if (level.getBlockState(floor).isFaceSturdy(level, floor, Direction.UP)
                    && level.getBlockState(above).getCollisionShape(level, above).isEmpty()
                    && level.getBlockState(second).getCollisionShape(level, second).isEmpty()) {
                return above;
            }
        }
        return null;
    }

    private static List<BlockPos> deliveryFloorCandidates(PositionRegion house) {
        var anchor = house.anchor();
        int centerX = Mth.floor(anchor.x());
        int centerY = Mth.floor(anchor.y());
        int centerZ = Mth.floor(anchor.z());
        var region = house.horizontalRegion();
        var candidates = new ArrayList<BlockPos>();
        for (int radius = 0; radius <= Math.min(6, Math.ceil(house.radius())); radius++) {
            for (int dx = -radius; dx <= radius; dx++) {
                for (int dz = -radius; dz <= radius; dz++) {
                    if (Math.max(Math.abs(dx), Math.abs(dz)) != radius
                            || !region.contains(centerX + dx + 0.5, centerZ + dz + 0.5)) continue;
                    for (int dy = 0; dy >= -3; dy--) {
                        candidates.add(new BlockPos(centerX + dx, centerY + dy, centerZ + dz));
                    }
                }
            }
        }
        return List.copyOf(candidates);
    }
}
