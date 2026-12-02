package net.methanium.veiled.server.item.physical;

import java.util.HashSet;
import java.util.Set;
import java.util.UUID;
import net.methanium.veiled.game.session.state.GameSession;
import net.methanium.veiled.game.items.item.model.ItemLocation;
import net.methanium.veiled.game.items.item.model.MatchItem;
import net.methanium.veiled.server.item.ItemStackAdapter;
import net.methanium.veiled.server.item.inventory.VeiledInventoryPolicy;
import net.methanium.veiled.server.match.MinecraftMatchHost;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.item.ItemStack;

public final class MatchItemCoordinator {
    private final MinecraftMatchHost host;
    private final ItemStackAdapter stacks = new ItemStackAdapter();

    public MatchItemCoordinator(MinecraftMatchHost host) { this.host = host; }

    public void restorePlayerInventory(GameSession session, UUID playerId) {
        reconcilePlayer(session, playerId);
    }

    public void reconcilePlayer(GameSession session, UUID playerId) {
        ServerPlayer player = host.player(playerId);
        if (player == null) return;
        var inventory = player.getInventory();
        boolean changed = false;
        Set<UUID> seenItems = new HashSet<>();
        for (int slot = 0; slot < inventory.getContainerSize(); slot++) {
            ItemStack stack = inventory.getItem(slot);
            if (stack.isEmpty()) continue;
            var identity = stacks.inspect(stack, session.matchId().value(), session.items());
            var replacement = switch (identity.identity()) {
                case OTHER_ITEM -> VeiledInventoryPolicy.allowedSlot(slot)
                    || VeiledInventoryPolicy.compatibleArmor(player, slot, stack) ? stack : ItemStack.EMPTY;
                case INVALID_MATCH_ITEM -> ItemStack.EMPTY;
                case MATCH_ITEM -> {
                    var item = identity.item();
                    boolean owned = VeiledInventoryPolicy.allowedSlot(slot) && item.location() instanceof ItemLocation.Held held
                        && held.playerId().equals(playerId) && held.slot() == slot && seenItems.add(item.id());
                    yield owned ? stacks.create(item) : ItemStack.EMPTY;
                }
            };
            if (replacement != stack && !ItemStack.matches(stack, replacement)) {
                inventory.setItem(slot, replacement);
                changed = true;
            }
        }

        for (UUID itemId : session.items().itemsHeldBy(playerId)) {
            MatchItem item = session.items().require(itemId);
            if (!(item.location() instanceof ItemLocation.Held held) || !held.playerId().equals(playerId)) continue;
            if (!VeiledInventoryPolicy.allowedSlot(held.slot()) || seenItems.contains(item.id())) continue;
            ItemStack target = inventory.getItem(held.slot());
            if (target.isEmpty()) {
                inventory.setItem(held.slot(), stacks.create(item));
                changed = true;
                seenItems.add(item.id());
            }
        }
        if (changed) {
            inventory.setChanged();
            player.containerMenu.broadcastChanges();
        }
    }

    public Set<UUID> refreshTransformedItems(GameSession session, Set<UUID> itemIds) {
        Set<UUID> holders = new HashSet<>();
        for (UUID itemId : itemIds) {
            if (session.items().require(itemId).location() instanceof ItemLocation.Held held) {
                holders.add(held.playerId());
            }
        }
        for (UUID holder : holders) {
            reconcilePlayer(session, holder);
        }

        Set<UUID> refreshed = new HashSet<>();
        for (UUID itemId : itemIds) {
            if (refreshTransformedItem(session, session.items().require(itemId))) {
                refreshed.add(itemId);
            }
        }
        return Set.copyOf(refreshed);
    }

    private boolean refreshTransformedItem(GameSession session, MatchItem item) {
        return switch (item.location()) {
            case ItemLocation.Held held -> {
                ServerPlayer player = host.player(held.playerId());
                if (player == null) yield false;
                ItemStack physical = player.getInventory().getItem(held.slot());
                var represented = stacks.inspectCurrent(physical, session.matchId().value(), session.items());
                yield represented.identity() == ItemStackAdapter.StackIdentity.MATCH_ITEM
                    && represented.item().id().equals(item.id());
            }
            case ItemLocation.Cursor cursor -> refreshCursor(session, cursor, item);
            case ItemLocation.Ground ground -> refreshGround(session, ground, item);
            case ItemLocation.Delivery ignored -> true;
            case ItemLocation.Contained ignored -> true;
            default -> true;
        };
    }

    private boolean refreshCursor(GameSession session, ItemLocation.Cursor cursor, MatchItem item) {
        ServerPlayer player = host.player(cursor.playerId());
        if (player == null || player.containerMenu.containerId != cursor.containerId()) return false;
        ItemStack carried = player.containerMenu.getCarried();
        if (!item.id().toString().equals(carried.get(net.methanium.veiled.item.VeiledItems.ITEM_INSTANCE))) {
            return false;
        }
        player.containerMenu.setCarried(stacks.create(item));
        player.containerMenu.broadcastChanges();
        return true;
    }

    private boolean refreshGround(GameSession session, ItemLocation.Ground ground, MatchItem item) {
        var entity = host.runtimeLevel().getEntity(ground.entityId());
        if (!(entity instanceof net.minecraft.world.entity.item.ItemEntity itemEntity)) return false;
        ItemStack current = itemEntity.getItem();
        if (!item.id().toString().equals(current.get(net.methanium.veiled.item.VeiledItems.ITEM_INSTANCE))) {
            return false;
        }
        itemEntity.setItem(stacks.create(item));
        return true;
    }
}
