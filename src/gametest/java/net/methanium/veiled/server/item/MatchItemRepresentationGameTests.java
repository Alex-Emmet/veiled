package net.methanium.veiled.server.item;

import net.methanium.veiled.game.items.item.model.*;
import net.methanium.veiled.game.items.item.transaction.*;

import java.util.List;
import java.util.UUID;
import net.fabricmc.fabric.api.gametest.v1.GameTest;
import net.methanium.veiled.game.items.item.transaction.ItemCustodyService;
import net.methanium.veiled.game.items.item.model.ItemLocation;
import net.methanium.veiled.game.items.item.model.ItemMutation;
import net.methanium.veiled.game.items.item.transaction.ItemService;
import net.methanium.veiled.item.VeiledItems;
import net.minecraft.gametest.framework.GameTestHelper;

public final class MatchItemRepresentationGameTests {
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
        player.discard();
        helper.succeed();
    }
}
