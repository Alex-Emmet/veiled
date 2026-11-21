package net.methanium.veiled.server;

import net.methanium.veiled.game.items.item.model.*;
import net.methanium.veiled.server.item.inventory.*;

import java.util.List;
import java.util.UUID;
import net.fabricmc.fabric.api.gametest.v1.GameTest;
import net.methanium.veiled.game.items.item.model.ItemKind;
import net.methanium.veiled.game.items.item.model.ItemLocation;
import net.methanium.veiled.game.items.photography.CameraState;
import net.methanium.veiled.map.model.position.PositionRegion;
import net.methanium.veiled.server.item.ItemStackAdapter;
import net.methanium.veiled.server.item.inventory.VeiledInventoryMenu;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.world.inventory.ContainerInput;

public final class CameraInventoryGameTests {
    @GameTest
    public void attachmentTransfersPreservePopupAndAuthoritativeLocations(GameTestHelper helper) {
        var manager = ServerRuntime.get(helper.getLevel().getServer());
        var player = ObserverTestMatch.player(manager, "CameraInventory");
        try (var match = new ObserverTestMatch(manager, helper.getLevel(),
                new PositionRegion(0, 80, 0, 0, 0, 1), List.of(player.getUUID()))) {
            var items = match.session.items();
            UUID owner = player.getUUID();
            var camera = items.create(ItemKind.CAMERA, new ItemLocation.Held(owner, 0), 0, 0);
            var lensA = items.create(UUID.randomUUID(), "veiled:lens_standard", new ItemLocation.Contained(camera.id(), 0), 0, 0);
            var lensB = items.create(UUID.randomUUID(), "veiled:lens_telephoto", new ItemLocation.Held(owner, 1), 0, 0);
            var invalid = items.create(ItemKind.DOCUMENT_FOLDER, new ItemLocation.Held(owner, 3), 0, 0);
            var photography = match.session.photography();
            photography.registerCamera(new CameraState(camera.id(), 35));
            photography.registerLens(lensA.id(), 28, 50);
            photography.registerLens(lensB.id(), 50, 100);
            var stacks = new ItemStackAdapter();
            player.getInventory().setItem(0, stacks.create(camera));
            player.getInventory().setItem(1, stacks.create(lensB));
            player.getInventory().setItem(3, stacks.create(invalid));
            var menu = new VeiledInventoryMenu(7, player.getInventory(), match.session, owner);
            player.containerMenu = menu;
            menu.togglePopup(player, camera.id(), 0);
            UUID popup = menu.popupSessionId();
            long generation = menu.popupGeneration();
            helper.assertTrue(menu.currentPopupState().containerSlots().equals(List.of(0, 1, 2))
                    && menu.currentPopupState().pageCount() == 1,
                "The camera popup must project the catalogue's lens, film and flash slots on one page");

            menu.clicked(VeiledInventoryMenu.POPUP_START, 0, ContainerInput.PICKUP, player);
            helper.assertTrue(items.require(lensA.id()).location().equals(new ItemLocation.Cursor(owner, 7)),
                "Removing the lens must move its authoritative identity to the cursor");
            helper.assertTrue(items.require(lensA.id()).revision() == lensA.revision() + 1,
                "Removing the lens must advance its revision");
            menu.clicked(2, 0, ContainerInput.PICKUP, player);
            helper.assertTrue(items.require(lensA.id()).location().equals(new ItemLocation.Held(owner, 2)),
                "Putting the old lens away must commit a held location");
            menu.clicked(1, 0, ContainerInput.PICKUP, player);
            helper.assertTrue(items.require(lensB.id()).location().equals(new ItemLocation.Cursor(owner, 7)),
                "Picking up the replacement must commit a cursor location");
            menu.clicked(VeiledInventoryMenu.POPUP_START, 0, ContainerInput.PICKUP, player);
            helper.assertTrue(items.require(lensB.id()).location().equals(new ItemLocation.Contained(camera.id(), 0))
                    && items.require(lensB.id()).revision() == lensB.revision() + 2 && menu.getCarried().isEmpty(),
                "Installing the replacement must commit the attachment and settle the cursor");
            helper.assertTrue(menu.matchesPopup(popup, generation), "Attachment transfers must retain the same popup session");

            menu.clicked(0, 0, ContainerInput.PICKUP, player);
            menu.clicked(2, 0, ContainerInput.SWAP, player);
            helper.assertTrue(items.require(camera.id()).equals(camera), "Pickup and swap must not move the popup source");
            menu.clicked(2, 4, ContainerInput.SWAP, player);
            helper.assertTrue(items.require(lensA.id()).location().equals(new ItemLocation.Held(owner, 4)),
                "An ordinary hotbar swap must remain available");
            menu.clicked(3, 0, ContainerInput.PICKUP, player);
            var before = items.require(invalid.id());
            var attachmentBefore = items.require(lensB.id());
            var popupBefore = menu.currentPopupState();
            menu.clicked(VeiledInventoryMenu.POPUP_START, 0, ContainerInput.PICKUP, player);
            helper.assertTrue(items.require(invalid.id()).equals(before)
                    && items.require(lensB.id()).equals(attachmentBefore) && menu.matchesPopup(popup, generation)
                    && menu.currentPopupState().equals(popupBefore),
                "An invalid attachment must preserve the cursor, attachment, revisions and popup");
            menu.clicked(VeiledInventoryMenu.POPUP_START + 1, 0, ContainerInput.PICKUP, player);
            helper.assertTrue(items.require(invalid.id()).equals(before) && menu.currentPopupState().equals(popupBefore),
                "A wrong-category film slot must reject the folder without changing popup state");
            menu.clicked(3, 0, ContainerInput.PICKUP, player);
            menu.togglePopup(player, invalid.id(), 3);
            helper.assertTrue(menu.isPopupOpen() && menu.popupSourceItemId().equals(invalid.id())
                    && !popup.equals(menu.popupSessionId()), "Right-clicking another container must replace the popup");
            checkFolderPages(helper, items, menu, player, invalid.id());
            menu.togglePopup(player, invalid.id(), 3);
            helper.assertTrue(!menu.isPopupOpen(), "Right-clicking the same container must close its popup");
            menu.removed(player);
            player.containerMenu = player.inventoryMenu;
        } finally {
            manager.server.getPlayerList().remove(player);
        }
        helper.succeed();
    }

    private static void checkFolderPages(GameTestHelper helper, net.methanium.veiled.game.items.item.transaction.ItemService items,
            VeiledInventoryMenu menu, net.minecraft.server.level.ServerPlayer player, UUID folder) {
        var last = items.create(ItemKind.LETTER, new ItemLocation.Contained(folder, 29), 0, 0);
        var first = menu.currentPopupState();
        helper.assertTrue(first.pageCount() == 5 && first.containerSlots().equals(List.of(0, 1, 2, 3, 4, 5)),
            "The folder popup must derive five six-cell pages from its thirty container slots");
        helper.assertTrue(menu.changePopupPage(player, first.popupSessionId(), first.generation(), 5) == null
                && menu.currentPopupState().equals(first), "A page past the end must be rejected without side effects");
        helper.assertTrue(menu.changePopupPage(player, first.popupSessionId(), first.generation() - 1, 4) == null
                && menu.currentPopupState().equals(first), "A stale generation must not change the page");
        var lastPage = menu.changePopupPage(player, first.popupSessionId(), first.generation(), 4);
        helper.assertTrue(lastPage != null && lastPage.page() == 4 && lastPage.generation() == first.generation() + 1
                && lastPage.containerSlots().equals(List.of(24, 25, 26, 27, 28, 29)),
            "The final page must map visible cells to absolute slots 24 through 29");
        helper.assertTrue(menu.popupSlot(5).isActive() && !menu.popupSlot(5).getItem().isEmpty()
                && last.id().toString().equals(menu.popupSlot(5).getItem().get(net.methanium.veiled.item.VeiledItems.ITEM_INSTANCE)),
            "The final visible cell must project the item in absolute slot 29");
        menu.clicked(VeiledInventoryMenu.POPUP_START + 5, 0, ContainerInput.PICKUP, player);
        helper.assertTrue(items.require(last.id()).location().equals(new ItemLocation.Cursor(player.getUUID(), menu.containerId)),
            "Clicking the final cell must take the item from absolute slot 29");
        menu.clicked(VeiledInventoryMenu.POPUP_START + 5, 0, ContainerInput.PICKUP, player);
        helper.assertTrue(items.require(last.id()).location().equals(new ItemLocation.Contained(folder, 29)),
            "Returning the item must restore absolute slot 29");
    }
}
