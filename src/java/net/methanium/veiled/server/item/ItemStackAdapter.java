package net.methanium.veiled.server.item;

import net.methanium.veiled.game.items.item.model.*;
import net.methanium.veiled.game.items.item.transaction.*;

import java.util.UUID;
import net.methanium.veiled.game.items.item.definitions.ItemDefinitionRegistry;
import net.methanium.veiled.game.items.item.model.ItemKind;
import net.methanium.veiled.game.items.item.model.ItemLocation;
import net.methanium.veiled.game.items.item.transaction.ItemService;
import net.methanium.veiled.game.items.item.model.MatchItem;
import net.methanium.veiled.item.VeiledItems;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.entity.player.Inventory;
import net.minecraft.world.item.ItemStack;

public final class ItemStackAdapter {
    public enum StackIdentity { MATCH_ITEM, OTHER_ITEM, INVALID_MATCH_ITEM }
    public record IdentityResult(StackIdentity identity, MatchItem item) {}
    public record IdentityPair(IdentityResult first, IdentityResult second) {
        public boolean valid() { return first.identity() != StackIdentity.INVALID_MATCH_ITEM && second.identity() != StackIdentity.INVALID_MATCH_ITEM; }
    }

    public IdentityPair inspectCurrentPair(ItemStack first, ItemStack second, UUID matchId, ItemService items) {
        return new IdentityPair(inspectCurrent(first, matchId, items), inspectCurrent(second, matchId, items));
    }

    public ItemStack create(MatchItem item) {
        ItemStack stack = new ItemStack(VeiledItems.get(item.definitionId()));
        stack.set(VeiledItems.ITEM_INSTANCE, item.id().toString());
        stack.set(VeiledItems.ITEM_DEFINITION, item.definitionId());
        stack.set(VeiledItems.ITEM_REVISION, item.revision());
        var definition = ItemDefinitionRegistry.standard().require(item.definitionId());
        switch (definition.usePresentation()) {
            case NONE -> { }
            case STACK_COUNT -> stack.setCount(item.remainingUses());
            case DAMAGE -> stack.set(net.minecraft.core.component.DataComponents.DAMAGE,
                definition.initialUses() - item.remainingUses());
        }
        return stack;
    }

    public MatchItem validate(ItemStack stack, UUID matchId, ItemService items) {
        IdentityResult result = inspectCurrent(stack, matchId, items);
        return result.identity() == StackIdentity.MATCH_ITEM ? result.item() : null;
    }

    public MatchItem held(ServerPlayer player, InteractionHand hand, ItemKind kind, UUID matchId, ItemService items) {
        var stack = player.getItemInHand(hand);
        if (VeiledItems.kind(stack.getItem()) != kind) return null;

        int slot = hand == InteractionHand.MAIN_HAND ? player.getInventory().getSelectedSlot() : Inventory.SLOT_OFFHAND;
        var item = validate(stack, matchId, items);
        return item != null && item.location().equals(new ItemLocation.Held(player.getUUID(), slot)) ? item : null;
    }

    public IdentityResult inspect(ItemStack stack, UUID matchId, ItemService items) {
        if (stack.isEmpty()) return new IdentityResult(StackIdentity.OTHER_ITEM, null);
        String instanceId = stack.get(VeiledItems.ITEM_INSTANCE);
        ItemKind kind = VeiledItems.kind(stack.getItem());
        if (instanceId == null) return new IdentityResult(kind == null ? StackIdentity.OTHER_ITEM
            : StackIdentity.INVALID_MATCH_ITEM, null);
        if (kind == null) return new IdentityResult(StackIdentity.INVALID_MATCH_ITEM, null);
        final UUID id;
        try {
            id = UUID.fromString(instanceId);
        } catch (IllegalArgumentException invalidId) {
            return new IdentityResult(StackIdentity.INVALID_MATCH_ITEM, null);
        }
        MatchItem item;
        try {
            item = items.require(id);
        } catch (IllegalArgumentException missing) {
            return new IdentityResult(StackIdentity.INVALID_MATCH_ITEM, null);
        }
        String definitionId = stack.get(VeiledItems.ITEM_DEFINITION);
        if (!item.matchId().equals(matchId) || item.kind() != kind
                || !item.definitionId().equals(definitionId)) {
            return new IdentityResult(StackIdentity.INVALID_MATCH_ITEM, null);
        }
        return new IdentityResult(StackIdentity.MATCH_ITEM, item);
    }

    public IdentityResult inspectCurrent(ItemStack stack, UUID matchId, ItemService items) {
        IdentityResult result = inspect(stack, matchId, items);
        if (result.identity() != StackIdentity.MATCH_ITEM) return result;

        var expected = create(result.item());
        var observation = stack.get(VeiledItems.LANTERN_OBSERVATION);
        if (result.item().kind() == ItemKind.LANTERN && observation != null) {
            expected.set(VeiledItems.LANTERN_OBSERVATION, observation);
        }
        if (!ItemStack.matches(stack, expected)) {
            return new IdentityResult(StackIdentity.INVALID_MATCH_ITEM, null);
        }
        return result;
    }

    public ItemStack refresh(ItemStack represented, UUID matchId, ItemService items) {
        IdentityResult result = inspect(represented, matchId, items);
        return result.identity() == StackIdentity.MATCH_ITEM ? create(result.item()) : represented;
    }
}
