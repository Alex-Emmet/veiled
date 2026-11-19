package net.methanium.veiled.server.observer;

import net.methanium.veiled.game.items.item.model.*;
import net.methanium.veiled.game.items.item.transaction.*;
import net.methanium.veiled.server.item.inventory.*;

import net.methanium.veiled.game.session.state.*;

import net.methanium.veiled.server.item.*;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import net.methanium.veiled.game.session.state.GameSession;
import net.methanium.veiled.game.session.state.MatchId;
import net.methanium.veiled.game.items.item.model.ItemLocation;
import net.methanium.veiled.game.items.item.transaction.ItemService;
import net.methanium.veiled.item.VeiledItems;
import net.methanium.veiled.server.item.inventory.VeiledInventoryPolicy;
import net.methanium.veiled.server.audience.ObserverEntry;
import net.methanium.veiled.server.item.ItemStackAdapter;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.item.ItemStack;

public final class ObserverToolkitService {
    public record Binding(UUID matchId, UUID observerSessionId, UUID itemId, int slot) {}
    private record Owned(Binding binding, ItemService items, GameSession session, ObserverEntry entry) {}
    private record Reconciliation(GameSession session, ObserverEntry entry) {}
    private record Retirement(UUID matchId, ItemService items, UUID playerId, UUID observerSessionId,
            UUID itemId, int slot, long tick) {}
    private final MinecraftServer server;
    private final net.methanium.veiled.server.audience.MatchAudienceService observers;
    private final ItemStackAdapter stacks = new ItemStackAdapter();
    private final Map<UUID, Owned> bindings = new HashMap<>();
    private final List<Retirement> pending = new ArrayList<>();
    private final Map<UUID, Reconciliation> reconciliation = new HashMap<>();

    public ObserverToolkitService(MinecraftServer server, net.methanium.veiled.server.audience.MatchAudienceService observers) {
        this.server = server;
        this.observers = observers;
    }

    public Binding binding(UUID playerId) {
        var owned = bindings.get(playerId);
        return owned == null || pending.stream().anyMatch(job -> job.itemId().equals(owned.binding().itemId()))
            ? null : owned.binding();
    }

    public void reconcile(ServerPlayer player, GameSession session, ObserverEntry entry) {
        try {
            reconcileNow(player, session, entry);
            reconciliation.remove(player.getUUID());
        } catch (RuntimeException failure) {
            reconciliation.put(player.getUUID(), new Reconciliation(session, entry));
            throw failure;
        }
    }

    private void reconcileNow(ServerPlayer player, GameSession session, ObserverEntry entry) {
        UUID id = player.getUUID();
        if (!entry.playerId().equals(id) || !entry.matchId().equals(session.matchId())
                || !observers.find(id).filter(entry::equals).isPresent())
            throw new IllegalStateException("Observer toolkit association mismatch");
        var owned = bindings.get(id);
        if (owned != null && isRetiring(owned.binding().itemId()))
            throw new IllegalStateException("Observer toolkit retirement is pending");
        if (owned != null && (!owned.binding().matchId().equals(session.matchId().value())
                || !owned.binding().observerSessionId().equals(entry.observerSessionId())))
            throw new IllegalStateException("Observer toolkit belongs to another association");
        if (owned == null) {
            int slot = -1;
            for (int candidate = VeiledInventoryPolicy.HOTBAR_START; candidate < VeiledInventoryPolicy.HOTBAR_END; candidate++) {
                if (VeiledInventoryPolicy.isHotbarSlot(candidate) && player.getInventory().getItem(candidate).isEmpty()
                        && session.items().occupant(new ItemLocation.Held(id, candidate)) == null) { slot = candidate; break; }
            }
            if (slot < 0) throw new IllegalStateException("No free observer toolkit slot");
            var item = session.items().create(UUID.randomUUID(), "veiled:grimoire", new ItemLocation.Held(id, slot), 0, session.currentTick());
            owned = new Owned(new Binding(session.matchId().value(), entry.observerSessionId(), item.id(), slot), session.items(), session, entry);
            bindings.put(id, owned);
        }
        var item = owned.items().require(owned.binding().itemId());
        if (!item.location().equals(new ItemLocation.Held(id, owned.binding().slot())))
            throw new IllegalStateException("Observer toolkit item is not held in its slot");
        var current = player.getInventory().getItem(owned.binding().slot());
        var expected = stacks.create(item);
        if (!current.isEmpty() && !item.id().toString().equals(current.get(VeiledItems.ITEM_INSTANCE)))
            throw new IllegalStateException("Observer toolkit slot is occupied");
        var inventory = player.getInventory();
        boolean changed = false;
        for (int slot = 0; slot < inventory.getContainerSize(); slot++) {
            if (slot != owned.binding().slot() && matches(inventory.getItem(slot), item.id())) {
                inventory.setItem(slot, ItemStack.EMPTY);
                changed = true;
            }
        }
        if (matches(player.containerMenu.getCarried(), item.id())) {
            player.containerMenu.setCarried(ItemStack.EMPTY);
            changed = true;
        }
        if (player.containerMenu != player.inventoryMenu && matches(player.inventoryMenu.getCarried(), item.id())) {
            player.inventoryMenu.setCarried(ItemStack.EMPTY);
            changed = true;
        }
        if (!ItemStack.isSameItemSameComponents(current, expected) || current.getCount() != expected.getCount()) {
            inventory.setItem(owned.binding().slot(), expected);
            changed = true;
        }
        if (changed) {
            inventory.setChanged();
            player.inventoryMenu.broadcastChanges();
            if (player.containerMenu != player.inventoryMenu) player.containerMenu.broadcastChanges();
        }
    }

    public void markDirty(UUID playerId) {
        var owned = bindings.get(playerId);
        if (owned != null) reconciliation.put(playerId, new Reconciliation(owned.session(), owned.entry()));
    }

    public void reconcileBoundSlots(ServerPlayer player) {
        var request = reconciliation.get(player.getUUID());
        if (request != null) reconcile(player, request.session(), request.entry());
    }

    public void retire(UUID playerId) {
        reconciliation.remove(playerId);
        var owned = bindings.get(playerId);
        if (owned == null || pending.stream().anyMatch(job -> job.itemId().equals(owned.binding().itemId()))) return;
        var binding = owned.binding();
        var job = new Retirement(binding.matchId(), owned.items(), playerId, binding.observerSessionId(),
            binding.itemId(), binding.slot(), owned.session().currentTick());
        pending.add(job);
        settle(job);
    }

    public void retry() {
        for (var entry : Map.copyOf(reconciliation).entrySet()) {
            var player = server.getPlayerList().getPlayer(entry.getKey());
            if (player == null) continue;
            try { reconcile(player, entry.getValue().session(), entry.getValue().entry()); }
            catch (RuntimeException failure) { net.methanium.veiled.Veiled.LOGGER.debug("Observer toolkit reconciliation will retry", failure); }
        }
        for (var job : List.copyOf(pending)) {
            try { settle(job); }
            catch (RuntimeException failure) { net.methanium.veiled.Veiled.LOGGER.warn("Observer toolkit retirement will retry for {}", job.playerId(), failure); }
        }
    }

    public boolean pendingForMatch(MatchId match) {
        return pending.stream().anyMatch(job -> job.matchId().equals(match.value())
            && !(job.items().require(job.itemId()).location() instanceof ItemLocation.Consumed));
    }

    private void settle(Retirement job) {
        if (!(job.items().require(job.itemId()).location() instanceof ItemLocation.Consumed))
            job.items().moveFromSystem(job.itemId(), new ItemLocation.Consumed(), job.tick());
        // Offline stack cleanup retains the item owner, without retaining the retired session.
        bindings.computeIfPresent(job.playerId(), (id, owned) ->
            owned.binding().matchId().equals(job.matchId())
                && owned.binding().observerSessionId().equals(job.observerSessionId())
                && owned.binding().itemId().equals(job.itemId()) ? null : owned);
        var player = server.getPlayerList().getPlayer(job.playerId());
        if (player == null) return;
        var inventory = player.getInventory();
        for (int slot = 0; slot < inventory.getContainerSize(); slot++) {
            if (matches(inventory.getItem(slot), job.itemId())) inventory.setItem(slot, ItemStack.EMPTY);
        }
        if (matches(player.containerMenu.getCarried(), job.itemId())) player.containerMenu.setCarried(ItemStack.EMPTY);
        if (player.containerMenu != player.inventoryMenu && matches(player.inventoryMenu.getCarried(), job.itemId()))
            player.inventoryMenu.setCarried(ItemStack.EMPTY);
        inventory.setChanged();
        player.containerMenu.broadcastChanges();
        pending.remove(job);
    }

    private boolean isRetiring(UUID itemId) {
        return pending.stream().anyMatch(job -> job.itemId().equals(itemId));
    }

    private static boolean matches(ItemStack stack, UUID id) {
        return id.toString().equals(stack.get(VeiledItems.ITEM_INSTANCE));
    }
}
