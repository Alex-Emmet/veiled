package net.methanium.veiled.server;

import net.methanium.veiled.server.runtime.*;

import net.fabricmc.fabric.api.gametest.v1.GameTest;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.world.SimpleContainer;
import net.minecraft.world.inventory.ChestMenu;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;

public final class WaitingInventoryGameTests {
    @GameTest
    public void waitingInventoryReachesFixedPoint(GameTestHelper helper) {
        var player = helper.makeMockServerPlayerInLevel();
        try {
            player.getInventory().clearContent();
            player.getInventory().setSelectedSlot(0);
            player.inventoryMenu.setCarried(ItemStack.EMPTY);
            for (var slot : player.inventoryMenu.slots) {
                slot.container.setItem(slot.getContainerSlot(), ItemStack.EMPTY);
            }
            InventoryProbe.start(player);
            assertStable(helper, player);

            player.getInventory().setItem(0, new ItemStack(Items.STONE));
            int broadcasts = InventoryProbe.broadcasts();
            helper.assertTrue(InventoryPolicy.enforce(player), "An inventory item must be removed");
            helper.assertTrue(InventoryPolicy.isEmpty(player), "The inventory must be empty");
            helper.assertTrue(InventoryProbe.closes() == 0, "Inventory cleanup must not close the default menu");
            helper.assertTrue(InventoryProbe.broadcasts() > broadcasts, "Inventory cleanup must synchronize the menu");
            assertStable(helper, player);

            player.inventoryMenu.setCarried(new ItemStack(Items.STONE));
            helper.assertTrue(InventoryPolicy.enforce(player), "A carried item must be removed");
            helper.assertTrue(player.inventoryMenu.getCarried().isEmpty(), "The cursor must be empty");
            assertStable(helper, player);

            var crafting = player.inventoryMenu.slots.get(1);
            crafting.container.setItem(crafting.getContainerSlot(), new ItemStack(Items.STONE));
            helper.assertTrue(InventoryPolicy.enforce(player), "Crafting storage must be cleared");
            helper.assertTrue(crafting.getItem().isEmpty(), "Crafting storage must be empty");
            assertStable(helper, player);

            player.getInventory().setSelectedSlot(2);
            helper.assertTrue(InventoryPolicy.enforce(player), "The selected slot must be reset");
            helper.assertTrue(player.getInventory().getSelectedSlot() == 0, "The selected slot must be zero");
            assertStable(helper, player);

            player.containerMenu = ChestMenu.threeRows(1, player.getInventory());
            helper.assertTrue(InventoryPolicy.enforce(player), "An empty external menu must be closed");
            helper.assertTrue(InventoryProbe.closes() == 1, "The empty external menu must close once");
            assertStable(helper, player);

            var chest = new SimpleContainer(27);
            chest.setItem(0, new ItemStack(Items.DIAMOND));
            player.containerMenu = ChestMenu.threeRows(1, player.getInventory(), chest);
            player.containerMenu.setCarried(new ItemStack(Items.STONE));
            helper.assertTrue(InventoryPolicy.enforce(player), "An external menu must be closed");
            helper.assertTrue(InventoryProbe.closes() == 2, "The external menu must close once");
            helper.assertTrue(player.containerMenu == player.inventoryMenu, "The default menu must be restored");
            helper.assertTrue(InventoryPolicy.isEmpty(player), "Items returned on close must be removed");
            helper.assertTrue(chest.getItem(0).is(Items.DIAMOND), "The external container must be untouched");
            assertStable(helper, player);

            InventoryPolicy.clear(player);
            helper.assertTrue(InventoryProbe.closes() == 3, "Transition cleanup must still force-close");
        } finally {
            InventoryProbe.stop();
            helper.getLevel().getServer().getPlayerList().remove(player);
        }
        helper.succeed();
    }

    private static void assertStable(GameTestHelper helper, net.minecraft.server.level.ServerPlayer player) {
        int closes = InventoryProbe.closes();
        int broadcasts = InventoryProbe.broadcasts();
        int mutations = InventoryProbe.mutations();
        helper.assertFalse(InventoryPolicy.enforce(player), "A compliant inventory must need no enforcement");
        helper.assertTrue(InventoryProbe.closes() == closes, "A compliant inventory must not close");
        helper.assertTrue(InventoryProbe.broadcasts() == broadcasts, "A compliant inventory must not broadcast");
        helper.assertTrue(InventoryProbe.mutations() == mutations, "A compliant inventory must not rewrite slots");
    }
}
