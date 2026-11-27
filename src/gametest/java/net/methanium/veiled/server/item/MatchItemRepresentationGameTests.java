package net.methanium.veiled.server.item;

import net.methanium.veiled.game.items.item.model.*;
import net.methanium.veiled.game.items.item.transaction.*;

import java.util.List;
import java.util.UUID;
import net.fabricmc.fabric.api.gametest.v1.GameTest;
import net.methanium.veiled.game.items.item.ItemApplicationService;
import net.methanium.veiled.game.items.item.transaction.ItemCustodyService;
import net.methanium.veiled.game.items.item.model.ItemKind;
import net.methanium.veiled.game.items.item.model.ItemLocation;
import net.methanium.veiled.game.items.item.model.ItemMutation;
import net.methanium.veiled.game.items.item.transaction.ItemService;
import net.methanium.veiled.item.VeiledItems;
import net.minecraft.gametest.framework.GameTestHelper;

public final class MatchItemRepresentationGameTests {
    @GameTest
    public void catalogueDefinitionsRegisterTheirExactMinecraftItems(GameTestHelper helper) {
        var catalogue = net.methanium.veiled.game.items.item.definitions.ItemDefinitionRegistry.standard();
        for (var definition : catalogue.all()) {
            var item = VeiledItems.get(definition.id());
            var registered = net.minecraft.core.registries.BuiltInRegistries.ITEM.getKey(item).toString();
            helper.assertTrue(registered.equals(definition.id()) && VeiledItems.kind(item) == definition.kind(),
                "Definition " + definition.id() + " must register under its ID with its exact kind");
            int maximumDamage = item.components().getOrDefault(net.minecraft.core.component.DataComponents.MAX_DAMAGE, 0);
            int maximumStack = item.getDefaultMaxStackSize();
            switch (definition.usePresentation()) {
                case DAMAGE -> helper.assertTrue(maximumDamage == definition.initialUses() && maximumStack == 1,
                    definition.id() + " durability must equal its catalogue uses");
                case STACK_COUNT -> helper.assertTrue(maximumDamage == 0 && maximumStack == 64,
                    definition.id() + " must stack to represent remaining exposures");
                case NONE -> helper.assertTrue(maximumDamage == 0 && maximumStack == 1,
                    definition.id() + " must not present uses");
            }
        }
        helper.assertTrue(VeiledItems.get(ItemKind.LENS) == VeiledItems.get("veiled:lens_standard")
                && VeiledItems.LENS == VeiledItems.get("veiled:lens_standard"),
            "The primary lens must remain the standard lens");
        helper.succeed();
    }

    @GameTest
    public void rejectedLanternPlacementKeepsTheHeldStackCurrent(GameTestHelper helper) {
        UUID player = UUID.randomUUID();
        UUID match = UUID.randomUUID();
        var items = new ItemService(match, new ItemCustodyService());
        var operations = new ItemApplicationService(items);
        var hand = new ItemLocation.Held(player, 0);
        var placed = new ItemLocation.Placed("minecraft:overworld", 0, 0, 0);
        var item = items.create(ItemKind.LANTERN, hand, 0, 1);
        var stacks = new ItemStackAdapter();
        var heldStack = stacks.create(item);

        var result = operations.moveLantern(player, UUID.randomUUID(), item.id(), hand, placed, item.revision(), 2,
            () -> false);

        helper.assertTrue(result.status() == ItemOperationResult.Status.REJECTED, "Rejected block changes cannot transfer custody");
        helper.assertTrue(item.equals(stacks.validate(heldStack, match, items)), "The original held stack must still validate");
        helper.assertTrue(item.id().equals(items.occupant(hand)) && items.occupant(placed) == null,
            "The lantern must remain in its held slot");
        helper.succeed();
    }

    @GameTest
    public void definitionIdentityAndRevisionAreValidatedAgainstDomainState(GameTestHelper helper) {
        var player = helper.makeMockServerPlayerInLevel();
        UUID matchId = UUID.randomUUID();
        ItemService items = new ItemService(matchId, new ItemCustodyService());
        var item = items.create(UUID.randomUUID(), "veiled:lens_telephoto",
            new ItemLocation.Held(player.getUUID(), 0), 0, 0);
        var stacks = new ItemStackAdapter();
        var stack = stacks.create(item);

        helper.assertTrue(stacks.inspectCurrent(stack, matchId, items).item().equals(item),
            "The telephoto stack should resolve to its exact match item");
        stack.set(VeiledItems.ITEM_DEFINITION, "veiled:lens_long");
        helper.assertTrue(stacks.inspectCurrent(stack, matchId, items).identity()
                == ItemStackAdapter.StackIdentity.INVALID_MATCH_ITEM,
            "Changing a physical definition must invalidate the item representation");

        stack = stacks.create(item);
        items.apply(List.of(new ItemMutation.SetUses(item.id(), 1)), 1);
        helper.assertTrue(stacks.inspectCurrent(stack, matchId, items).identity()
                == ItemStackAdapter.StackIdentity.INVALID_MATCH_ITEM,
            "A stale revision must not represent the committed item");
        helper.assertTrue(stacks.inspectCurrent(stacks.create(items.require(item.id())), matchId, items).identity()
                == ItemStackAdapter.StackIdentity.MATCH_ITEM,
            "A refreshed stack should represent the latest committed revision");
        checkToolUses(helper, player.getUUID(), matchId, items);
        player.discard();
        helper.succeed();
    }

    // Consumed tool uses project as registered damage while keeping identity and revision.
    private static void checkToolUses(GameTestHelper helper, UUID owner, UUID matchId, ItemService items) {
        var stacks = new ItemStackAdapter();
        var crowbar = items.create(UUID.randomUUID(), "veiled:crowbar", new ItemLocation.Held(owner, 1), 5, 0);
        var fresh = stacks.create(crowbar);
        helper.assertTrue(fresh.getMaxDamage() == 5 && fresh.getDamageValue() == 0,
            "A fresh crowbar must expose its registered durability without damage");

        var used = items.consumeUse(owner, crowbar.id(), 2);
        var stack = stacks.create(used);
        helper.assertTrue(stack.getMaxDamage() == 5 && stack.getDamageValue() == 2 && used.remainingUses() == 3,
            "Consumed uses must project as registered damage");
        helper.assertTrue(stacks.inspectCurrent(stack, matchId, items).identity() == ItemStackAdapter.StackIdentity.MATCH_ITEM
                && stack.get(VeiledItems.ITEM_REVISION) == crowbar.revision() + 1,
            "The damaged stack must keep the committed identity and revision");
        helper.assertTrue(stacks.inspectCurrent(fresh, matchId, items).identity() == ItemStackAdapter.StackIdentity.INVALID_MATCH_ITEM,
            "The pre-use stack must be stale after consumption");

        var empty = items.create(UUID.randomUUID(), "veiled:lockpick", new ItemLocation.Held(owner, 2), 0, 0);
        var emptyStack = stacks.create(empty);
        helper.assertTrue(empty.remainingUses() == 0 && emptyStack.getMaxDamage() == 10 && emptyStack.getDamageValue() == 10,
            "An explicitly empty lockpick must stay empty rather than default to fresh uses");
        var film = stacks.create(items.create(UUID.randomUUID(), "veiled:film_bw", new ItemLocation.Held(owner, 3), 0, 0));
        helper.assertTrue(film.getCount() == 20, "Fresh film must project its default exposures as stack count");
    }
}
