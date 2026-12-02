package net.methanium.veiled.server.item.physical;

import net.methanium.veiled.game.items.item.transaction.ItemCommitFailureException;

import net.methanium.veiled.game.items.item.model.*;
import net.methanium.veiled.server.item.inventory.*;

import net.methanium.veiled.server.item.*;

import net.methanium.veiled.game.session.state.*;

import java.util.ArrayList;
import java.util.List;
import java.util.Objects;
import java.util.UUID;

import net.methanium.veiled.Veiled;
import net.methanium.veiled.game.session.state.GameSession;
import net.methanium.veiled.game.items.item.model.ItemLocation;
import net.methanium.veiled.game.items.item.model.ItemMutation;
import net.methanium.veiled.game.items.item.model.MatchItem;
import net.methanium.veiled.item.VeiledItems;
import net.methanium.veiled.network.payload.inventory.InteractGroundItemPayload;
import net.methanium.veiled.server.GameManager;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.ai.attributes.Attributes;
import net.minecraft.world.entity.item.ItemEntity;
import net.minecraft.world.entity.player.Inventory;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.ClipContext;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.HitResult;
import net.minecraft.world.phys.Vec3;

public final class GroundItemInteractionService {
    public enum Outcome { APPLIED, NO_CHANGE, REJECTED }

    private static final double SELECTION_MARGIN = 0.25;
    private final GroundItemMaterializer materializer = new GroundItemMaterializer();
    private final ItemStackAdapter stacks = new ItemStackAdapter();

    public Outcome interact(GameManager manager, GameSession session, ServerPlayer player,
            InteractGroundItemPayload payload) {
        if (!GroundItemInteractionPolicy.canInteract(manager, session, player)
                || !session.matchId().value().equals(payload.matchId())) return Outcome.REJECTED;
        var resolved = player.level().getEntity(payload.entityId());
        if (!(resolved instanceof ItemEntity target) || target.isRemoved()
                || !target.getUUID().equals(payload.entityUuid())) return Outcome.NO_CHANGE;
        if (!visibleTarget(player, target)) return Outcome.NO_CHANGE;

        String representedId = target.getItem().get(VeiledItems.ITEM_INSTANCE);
        UUID currentId = null;
        if (representedId != null) {
            try { currentId = UUID.fromString(representedId); }
            catch (IllegalArgumentException malformed) { return Outcome.NO_CHANGE; }
        }
        Long revision = target.getItem().get(VeiledItems.ITEM_REVISION);
        if (!Objects.equals(currentId, payload.expectedItemId())
                || currentId != null && (revision == null || revision.longValue() != payload.expectedRevision())) {
            return Outcome.NO_CHANGE;
        }

        int slot = player.getInventory().getSelectedSlot();
        if (slot < 0 || slot >= 9) return Outcome.NO_CHANGE;
        ItemStack incoming = target.getItem().copy();
        if (incoming.isEmpty()) return Outcome.NO_CHANGE;
        ItemStack outgoing = player.getInventory().getItem(slot).copy();
        ItemLocation.Ground groundLocation = new ItemLocation.Ground(target.getUUID());
        MatchItem groundItem;
        MatchItem heldItem;
        try {
            groundItem = represented(session, incoming, groundLocation);
            heldItem = represented(session, outgoing, new ItemLocation.Held(player.getUUID(), slot));
        } catch (InvalidRepresentation invalid) {
            return Outcome.NO_CHANGE;
        }
        if (heldItem != null && !session.items().controls(player.getUUID(), heldItem.id())) return Outcome.NO_CHANGE;

        UUID replacementId = outgoing.isEmpty() ? null : UUID.randomUUID();
        ItemEntity replacement = null;
        if (replacementId != null) {
            replacement = materializer.create((net.minecraft.server.level.ServerLevel) player.level(), replacementId, target.position(), outgoing);
            if (!materializer.spawn((net.minecraft.server.level.ServerLevel) player.level(), replacement)) return Outcome.NO_CHANGE;
        }

        List<ItemMutation> moves = new ArrayList<>(2);
        if (groundItem != null) moves.add(new ItemMutation.Move(groundItem.id(),
            new ItemLocation.Held(player.getUUID(), slot), groundItem.revision()));
        if (heldItem != null) {
            if (!session.itemSystems().definitions().require(heldItem.definitionId()).droppable()) {
                if (replacement != null) replacement.discard();
                return Outcome.REJECTED;
            }
            moves.add(new ItemMutation.Move(heldItem.id(),
                new ItemLocation.Ground(replacementId), heldItem.revision()));
        }
        try {
            if (!moves.isEmpty()) session.items().apply(moves, session.currentTick());
        } catch (IllegalArgumentException | IllegalStateException rejected) {
            if (replacement != null) replacement.discard();
            return Outcome.NO_CHANGE;
        } catch (RuntimeException failure) {
            if (replacement != null) replacement.discard();
            if (failure instanceof ItemCommitFailureException fault) manager.recordItemCommitFault(session, fault);
            Veiled.LOGGER.error("Ground-item exchange failed in match {} for ground item {} and held item {}",
                session.matchId().value(), groundItem == null ? null : groundItem.id(),
                heldItem == null ? null : heldItem.id(), failure);
            throw failure;
        }

        player.getInventory().setItem(slot, groundItem == null
            ? incoming : stacks.create(session.items().require(groundItem.id())));
        if (replacement != null && heldItem != null) {
            replacement.setItem(stacks.create(session.items().require(heldItem.id())));
        }
        player.getInventory().setChanged();
        player.containerMenu.broadcastChanges();
        target.discard();
        synchronize(session, groundItem, heldItem);
        return Outcome.APPLIED;
    }

    public Outcome dropSelected(ServerPlayer player, boolean entireStack) {
        return dropSelected(player, entireStack, ItemLaunch.ordinary(player));
    }

    public Outcome dropSelected(ServerPlayer player, boolean entireStack, ItemLaunch launch) {
        Outcome outcome = dropSlot(player, player.getInventory().getSelectedSlot(), entireStack, launch);
        if (outcome != Outcome.APPLIED) resynchronizeInventory(player);
        return outcome;
    }

    public Outcome dropSlot(ServerPlayer player, int slot, boolean entireStack) {
        return dropSlot(player, slot, entireStack, ItemLaunch.ordinary(player));
    }

    public Outcome dropSlot(ServerPlayer player, int slot, boolean entireStack, ItemLaunch launch) {
        GameManager manager = net.methanium.veiled.server.ServerRuntime.find(player.level().getServer());
        GameSession session = manager == null ? null : manager.session();
        if (!GroundItemInteractionPolicy.canInteract(manager, session, player)) return Outcome.REJECTED;
        if (!net.methanium.veiled.server.item.inventory.VeiledInventoryPolicy.visibleSlot(slot)) return Outcome.REJECTED;
        Inventory inventory = player.getInventory();
        ItemStack represented = inventory.getItem(slot);
        if (represented.isEmpty()) return Outcome.NO_CHANGE;
        var identity = stacks.inspectCurrent(represented, session.matchId().value(), session.items());
        if (identity.identity() == ItemStackAdapter.StackIdentity.INVALID_MATCH_ITEM) return Outcome.NO_CHANGE;
        MatchItem item = identity.item();
        if (item != null && (!(item.location() instanceof ItemLocation.Held held)
                || !held.playerId().equals(player.getUUID()) || held.slot() != slot
                || !session.items().controls(player.getUUID(), item.id()))) return Outcome.NO_CHANGE;
        if (item != null && !session.itemSystems().definitions().require(item.definitionId()).droppable()) {
            return Outcome.REJECTED;
        }

        int count = item == null && !entireStack ? 1 : represented.getCount();
        ItemStack dropped = represented.copy();
        dropped.setCount(count);
        ItemStack remaining = represented.copy();
        remaining.shrink(count);
        UUID entityId = UUID.randomUUID();
        ItemEntity entity = materializer.create((net.minecraft.server.level.ServerLevel) player.level(), entityId, materializer.dropPosition(player), dropped);
        entity.setDeltaMovement(launch.velocity());
        if (!materializer.spawn((net.minecraft.server.level.ServerLevel) player.level(), entity)) return Outcome.NO_CHANGE;
        if (item != null) {
            try {
                session.items().apply(List.of(new ItemMutation.Move(item.id(),
                    new ItemLocation.Ground(entityId), item.revision())), session.currentTick());
                entity.setItem(stacks.create(session.items().require(item.id())));
            } catch (IllegalArgumentException | IllegalStateException rejected) {
                entity.discard();
                return Outcome.NO_CHANGE;
            } catch (RuntimeException failure) {
                entity.discard();
                if (failure instanceof ItemCommitFailureException fault) manager.recordItemCommitFault(session, fault);
                Veiled.LOGGER.error("Ground drop failed in match {} for item {}", session.matchId().value(), item.id(), failure);
                throw failure;
            }
        }
        inventory.setItem(slot, remaining);
        inventory.setChanged();
        player.containerMenu.broadcastChanges();
        synchronize(session, item);
        return Outcome.APPLIED;
    }

    public Outcome dropCursor(ServerPlayer player, int containerId, ItemStack cursor) {
        GameManager manager = net.methanium.veiled.server.ServerRuntime.find(player.level().getServer());
        GameSession session = manager == null ? null : manager.session();
        if (!GroundItemInteractionPolicy.canInteract(manager, session, player) || cursor.isEmpty()) return Outcome.REJECTED;
        var identity = stacks.inspectCurrent(cursor, session.matchId().value(), session.items());
        if (identity.identity() == ItemStackAdapter.StackIdentity.INVALID_MATCH_ITEM) return Outcome.NO_CHANGE;
        MatchItem item = identity.item();
        if (item != null && (!item.location().equals(new ItemLocation.Cursor(player.getUUID(), containerId))
                || !session.items().controls(player.getUUID(), item.id()))) return Outcome.NO_CHANGE;
        if (item != null && !session.itemSystems().definitions().require(item.definitionId()).droppable()) return Outcome.REJECTED;
        UUID entityId = UUID.randomUUID();
        ItemEntity entity = materializer.create((net.minecraft.server.level.ServerLevel) player.level(), entityId, materializer.dropPosition(player), cursor);
        entity.setDeltaMovement(player.getViewVector(1.0F).scale(0.2).add(0, 0.1, 0));
        if (!materializer.spawn((net.minecraft.server.level.ServerLevel) player.level(), entity)) return Outcome.NO_CHANGE;
        if (item != null) {
            try {
                session.items().apply(List.of(new ItemMutation.Move(item.id(), new ItemLocation.Ground(entityId), item.revision())),
                    session.currentTick());
            } catch (IllegalArgumentException | IllegalStateException rejected) {
                entity.discard();
                return Outcome.NO_CHANGE;
            } catch (RuntimeException failure) {
                entity.discard();
                if (failure instanceof ItemCommitFailureException fault) manager.recordItemCommitFault(session, fault);
                Veiled.LOGGER.error("Cursor drop failed in match {} for item {}", session.matchId().value(), item.id(), failure);
                throw failure;
            }
            entity.setItem(stacks.create(session.items().require(item.id())));
        }
        player.containerMenu.setCarried(ItemStack.EMPTY);
        player.containerMenu.broadcastChanges();
        synchronize(session, item);
        return Outcome.APPLIED;
    }

    private static void synchronize(GameSession session, MatchItem... items) {
        var ids = new java.util.HashSet<UUID>();
        for (MatchItem item : items) if (item != null) ids.add(item.id());
        if (ids.isEmpty()) return;
        try {
            session.host().synchronizeTransformedItems(session, ids);
        } catch (RuntimeException failure) {
            Veiled.LOGGER.error("Could not synchronize committed ground-item transfer in match {} for items {}",
                session.matchId().value(), ids, failure);
        }
    }

    private static void resynchronizeInventory(ServerPlayer player) {
        player.getInventory().setChanged();
        player.inventoryMenu.broadcastFullState();
        if (player.containerMenu != player.inventoryMenu) player.containerMenu.broadcastFullState();
    }

    private MatchItem represented(GameSession session, ItemStack stack, ItemLocation expected) {
        var result = stacks.inspectCurrent(stack, session.matchId().value(), session.items());
        if (result.identity() == ItemStackAdapter.StackIdentity.INVALID_MATCH_ITEM) throw new InvalidRepresentation();
        MatchItem item = result.item();
        if (item != null && !item.location().equals(expected)) throw new InvalidRepresentation();
        return item;
    }

    private static final class InvalidRepresentation extends RuntimeException {}

    private static boolean visibleTarget(ServerPlayer player, ItemEntity target) {
        if (target.level() != player.level() || target.position().distanceToSqr(player.position()) > 64 * 64) return false;
        Vec3 eye = player.getEyePosition();
        double reach = player.getAttributeValue(Attributes.ENTITY_INTERACTION_RANGE);
        Vec3 end = eye.add(player.getViewVector(1.0F).scale(reach));
        var intersection = target.getBoundingBox().inflate(SELECTION_MARGIN).clip(eye, end);
        if (intersection.isEmpty()) return false;
        Vec3 hit = intersection.get();
        var block = player.level().clip(new ClipContext(eye, hit, ClipContext.Block.COLLIDER,
            ClipContext.Fluid.NONE, player));
        if (block.getType() != HitResult.Type.MISS
                && eye.distanceToSqr(block.getLocation()) < eye.distanceToSqr(hit)) return false;
        double targetDistance = eye.distanceToSqr(hit);
        for (ItemEntity other : player.level().getEntitiesOfClass(ItemEntity.class,
                new AABB(eye, end).inflate(SELECTION_MARGIN), entity -> !entity.isRemoved() && entity != target)) {
            var otherHit = other.getBoundingBox().inflate(SELECTION_MARGIN).clip(eye, end);
            if (otherHit.isPresent() && eye.distanceToSqr(otherHit.get()) < targetDistance) return false;
        }
        return true;
    }
}
