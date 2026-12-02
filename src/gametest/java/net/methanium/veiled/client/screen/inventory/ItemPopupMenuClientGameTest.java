package net.methanium.veiled.client.screen.inventory;

import net.methanium.veiled.client.screen.*;

import net.methanium.veiled.game.items.item.model.*;
import net.methanium.veiled.server.item.inventory.*;


import java.util.UUID;
import net.fabricmc.fabric.api.client.gametest.v1.FabricClientGameTest;
import net.fabricmc.fabric.api.client.gametest.v1.context.ClientGameTestContext;
import net.methanium.veiled.game.items.item.model.ItemKind;
import net.methanium.veiled.item.VeiledItems;
import net.methanium.veiled.network.payload.inventory.InventoryMenuKey;
import net.methanium.veiled.network.payload.inventory.PopupStatePayload;
import net.methanium.veiled.server.item.inventory.VeiledInventoryMenu;
import net.minecraft.network.chat.Component;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.inventory.ContainerInput;
import net.minecraft.client.input.MouseButtonEvent;
import net.minecraft.client.input.MouseButtonInfo;
import net.minecraft.client.input.KeyEvent;
import com.mojang.blaze3d.platform.InputConstants;

@SuppressWarnings("UnstableApiUsage")
public final class ItemPopupMenuClientGameTest implements FabricClientGameTest {
    @Override
    public void runTest(ClientGameTestContext context) {
        try (var world = context.worldBuilder().create()) {
            context.waitFor(client -> client.player != null);
            context.runOnClient(client -> {
                var inventory = client.player.getInventory();
                inventory.setItem(0, new ItemStack(VeiledItems.CAMERA));
                inventory.setItem(1, new ItemStack(VeiledItems.DOCUMENT_FOLDER));
                inventory.setItem(2, new ItemStack(VeiledItems.CAMERA_CASE));
                int containerId = client.player.containerMenu.containerId;
                var keyedMenu = new VeiledInventoryMenu(containerId, inventory, UUID.randomUUID());
                var key = keyedMenu.menuKey(UUID.randomUUID());
                var replacement = new InventoryMenuKey(key.matchId(), UUID.randomUUID(), key.containerId());
                if (!keyedMenu.matches(key) || keyedMenu.matches(replacement)) {
                    throw new AssertionError("A late reply for a replacement menu with the same container ID was accepted");
                }

                var menu = new VeiledInventoryMenu(containerId, inventory);
                menu.setPopupState(new PopupStatePayload(key, true, UUID.randomUUID(),
                    UUID.randomUUID(), 0, 0, 1, java.util.List.of(0, 1, 2), 1));
                if (!menu.isPopupOpen() || !menu.popupSlot(0).isActive() || !menu.popupSlot(2).isActive()
                        || menu.popupSlot(3).isActive()) {
                    throw new AssertionError("Camera popup did not activate exactly its three attachment slots");
                }
                menu.setPopupState(PopupStatePayload.closed(key, 0));
                if (!menu.isPopupOpen()) throw new AssertionError("Stale popup state replaced a newer state");

                var finalPage = java.util.List.of(24, 25, 26, 27, 28, 29);
                menu.setPopupState(new PopupStatePayload(key, true, UUID.randomUUID(),
                    UUID.randomUUID(), 1, 4, 5, finalPage, 2));
                if (!menu.isPopupOpen() || menu.popupPage() != 4 || menu.popupPageCount() != 5
                        || !menu.popupContainerSlots().equals(finalPage)
                        || java.util.stream.IntStream.range(0, VeiledInventoryMenu.POPUP_CAPACITY)
                            .anyMatch(index -> !menu.popupSlot(index).isActive())) {
                    throw new AssertionError("Folder popup did not activate its server-projected final page");
                }
                var folderCells = ItemPopupDefinition.forPage(ItemKind.DOCUMENT_FOLDER, menu.popupContainerSlots()).cells();
                if (!(folderCells.getLast() instanceof ItemPopupDefinition.PopupCell.Storage storage) || storage.containerSlot() != 29
                        || ItemPopupDefinition.forPage(ItemKind.DOCUMENT_FOLDER, java.util.List.of(30)) != null) {
                    throw new AssertionError("Folder cells did not follow the accepted absolute slot mapping");
                }
                if (!menu.popupSlot(5).mayPlace(new ItemStack(VeiledItems.LETTER))
                        || menu.popupSlot(5).mayPlace(new ItemStack(VeiledItems.CAMERA))) {
                    throw new AssertionError("Final folder cell did not apply absolute slot 29's paper category");
                }
                long beforeStale = menu.popupGeneration();
                menu.setPopupState(new PopupStatePayload(key, true, UUID.randomUUID(),
                    UUID.randomUUID(), 1, 0, 5, java.util.List.of(0, 1, 2, 3, 4, 5), 1));
                if (menu.popupPage() != 4 || menu.popupGeneration() != beforeStale) {
                    throw new AssertionError("A stale popup generation replaced the current page");
                }
                menu.setPopupState(new PopupStatePayload(key, true, UUID.randomUUID(),
                    UUID.randomUUID(), 2, 0, 1, java.util.List.of(0, 1, 2, 3), 3));
                if (!menu.isPopupOpen() || java.util.stream.IntStream.range(0, 4)
                        .anyMatch(index -> !menu.popupSlot(index).isActive()) || menu.popupSlot(4).isActive()) {
                    throw new AssertionError("Camera case did not activate exactly its four camera slots");
                }

                var screen = new VeiledScreen(menu, client.player,
                    Component.translatable("screen.veiled.main"));
                var previousMenu = client.player.containerMenu;
                client.player.containerMenu = menu;
                client.gui.setScreen(screen);
                if (client.gui.screen() != screen) throw new AssertionError("Could not install the local popup test screen");
                if (ItemPopupDefinition.forKind(ItemKind.CAMERA) == null
                        || ItemPopupDefinition.forKind(ItemKind.DOCUMENT_FOLDER) == null
                        || ItemPopupDefinition.forKind(ItemKind.CAMERA_CASE) == null) {
                    throw new AssertionError("Supported inventory items have no inline popup definition");
                }
                inventory.setItem(3, new ItemStack(net.minecraft.world.item.Items.STONE));
                var slot = menu.getSlot(3);
                screen.mouseClicked(new MouseButtonEvent(HotbarLayout.x(screen.width) + slot.x + 8,
                    HotbarLayout.y(screen.height) + slot.y + 8,
                    new MouseButtonInfo(InputConstants.MOUSE_BUTTON_LEFT, 0)), false);
                if (!menu.isPopupOpen() || menu.getCarried().isEmpty() || !inventory.getItem(3).isEmpty()) {
                    throw new AssertionError("Outside-popup click did not reach the inventory while preserving the popup");
                }
                net.methanium.veiled.client.screen.inventory.HotbarScreenTestAccess.clickSlot(screen, menu.getSlot(4), 4, 0, ContainerInput.PICKUP);
                if (!menu.isPopupOpen() || !menu.getCarried().isEmpty() || inventory.getItem(4).isEmpty()) {
                    throw new AssertionError("Placing the carried item closed the popup or failed to move it");
                }
                net.methanium.veiled.client.screen.inventory.HotbarScreenTestAccess.clickSlot(screen, menu.getSlot(4), 4, 5, ContainerInput.SWAP);
                if (!inventory.getItem(4).isEmpty() || inventory.getItem(5).isEmpty() || !menu.isPopupOpen()) {
                    throw new AssertionError("Ordinary hotbar swap was blocked by an unrelated popup");
                }
                net.methanium.veiled.client.screen.inventory.HotbarScreenTestAccess.clickSlot(screen, menu.getSlot(5), 5, 2, ContainerInput.SWAP);
                if (inventory.getItem(5).isEmpty() || inventory.getItem(2).getItem() != VeiledItems.CAMERA_CASE) {
                    throw new AssertionError("Swap moved the locked popup source");
                }
                UUID popup = menu.popupSessionId();
                screen.popupRejected(UUID.randomUUID(), menu.popupGeneration(), "screen.veiled.popup.item_rejected");
                screen.popupRejected(popup, menu.popupGeneration() - 1, "screen.veiled.popup.item_rejected");
                if (feedback(screen) != null) throw new AssertionError("Stale popup feedback was accepted");
                screen.popupRejected(popup, menu.popupGeneration(), "screen.veiled.popup.item_rejected");
                if (feedback(screen) == null) throw new AssertionError("Current popup feedback was ignored");
                for (int tick = 0; tick < 60; tick++) screen.containerTick();
                if (feedback(screen) != null) throw new AssertionError("Popup feedback did not expire");
                screen.popupRejected(popup, menu.popupGeneration(), "screen.veiled.popup.item_rejected");
                menu.setPopupState(PopupStatePayload.closed(key, 4));
                screen.popupStateChanged(true, true);
                if (feedback(screen) != null) throw new AssertionError("Popup change retained old feedback");
                screen.popupRejected(popup, 3, "screen.veiled.popup.item_rejected");
                if (feedback(screen) != null) throw new AssertionError("Closed popup accepted feedback");
                checkSamePopupRefresh(menu, screen, inventory, key);
                menu.setPopupState(new PopupStatePayload(key, true, UUID.randomUUID(), UUID.randomUUID(), 0, 0, 1,
                    java.util.List.of(0, 1, 2), menu.popupGeneration() + 1));
                screen.keyPressed(new KeyEvent(InputConstants.KEY_ESCAPE, 0, 0));
                if (client.gui.screen() == screen) throw new AssertionError("Escape only dismissed the popup");
                client.gui.setScreen(null);
                client.player.containerMenu = previousMenu;
                inventory.setItem(0, ItemStack.EMPTY);
                inventory.setItem(1, ItemStack.EMPTY);
                inventory.setItem(2, ItemStack.EMPTY);
                inventory.setItem(3, ItemStack.EMPTY);
                inventory.setItem(4, ItemStack.EMPTY);
                inventory.setItem(5, ItemStack.EMPTY);
                inventory.setItem(6, ItemStack.EMPTY);
            });
        }
    }

    // A refresh within one popup keeps a valid selection and feedback; a replacement popup clears them.
    private static void checkSamePopupRefresh(VeiledInventoryMenu menu, VeiledScreen screen,
            net.minecraft.world.entity.player.Inventory inventory, InventoryMenuKey key) {
        inventory.setItem(6, new ItemStack(VeiledItems.FINGERPRINT_POWDER));
        UUID session = UUID.randomUUID();
        UUID source = UUID.randomUUID();
        long generation = menu.popupGeneration() + 1;
        menu.setPopupState(new PopupStatePayload(key, true, session, source, 6, 0, 1, java.util.List.of(), generation));
        screen.popupStateChanged(true, true);
        setSelectedAction(screen, "inspect_item");
        screen.popupRejected(session, generation, "screen.veiled.popup.item_rejected");
        menu.setPopupState(new PopupStatePayload(key, true, session, source, 6, 0, 1, java.util.List.of(), generation));
        screen.popupStateChanged(false, false);
        if (!"inspect_item".equals(selectedAction(screen)) || feedback(screen) == null) {
            throw new AssertionError("A same-generation refresh discarded the popup selection or feedback");
        }
        menu.setPopupState(new PopupStatePayload(key, true, session, source, 6, 0, 1, java.util.List.of(), generation + 1));
        screen.popupStateChanged(false, true);
        if (!"inspect_item".equals(selectedAction(screen)) || feedback(screen) != null) {
            throw new AssertionError("A same-popup generation refresh must keep the selection and clear old feedback");
        }
        menu.setPopupState(new PopupStatePayload(key, true, UUID.randomUUID(), UUID.randomUUID(), 6, 0, 1,
            java.util.List.of(), generation + 2));
        screen.popupStateChanged(true, true);
        if (selectedAction(screen) != null) throw new AssertionError("A replacement popup retained the old selection");
    }

    private static java.lang.reflect.Field selectedActionField() throws ReflectiveOperationException {
        var field = VeiledScreen.class.getDeclaredField("selectedPopupAction");
        field.setAccessible(true);
        return field;
    }

    private static String selectedAction(VeiledScreen screen) {
        try { return (String) selectedActionField().get(screen); }
        catch (ReflectiveOperationException failure) { throw new AssertionError(failure); }
    }

    private static void setSelectedAction(VeiledScreen screen, String action) {
        try { selectedActionField().set(screen, action); }
        catch (ReflectiveOperationException failure) { throw new AssertionError(failure); }
    }

    private static Component feedback(VeiledScreen screen) {
        try {
            var presenterField = VeiledScreen.class.getDeclaredField("popup");
            presenterField.setAccessible(true);
            var presenter = presenterField.get(screen);
            var field = ItemPopupPresenter.class.getDeclaredField("popupFeedback");
            field.setAccessible(true);
            return (Component) field.get(presenter);
        } catch (ReflectiveOperationException failure) { throw new AssertionError(failure); }
    }
}
