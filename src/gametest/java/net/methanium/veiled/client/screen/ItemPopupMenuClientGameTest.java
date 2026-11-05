package net.methanium.veiled.client.screen;

import java.util.UUID;
import net.fabricmc.fabric.api.client.gametest.v1.FabricClientGameTest;
import net.fabricmc.fabric.api.client.gametest.v1.context.ClientGameTestContext;
import net.methanium.veiled.game.item.ItemKind;
import net.methanium.veiled.item.VeiledItems;
import net.methanium.veiled.network.payload.inventory.PopupStatePayload;
import net.methanium.veiled.server.item.VeiledInventoryMenu;
import net.minecraft.network.chat.Component;
import net.minecraft.world.item.ItemStack;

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
                var menu = new VeiledInventoryMenu(client.player.containerMenu.containerId, inventory);

                menu.setPopupState(new PopupStatePayload(menu.containerId, true, UUID.randomUUID(),
                    UUID.randomUUID(), 0, 0, 1));
                if (!menu.isPopupOpen() || !menu.popupSlot(0).isActive() || !menu.popupSlot(2).isActive()
                        || menu.popupSlot(3).isActive()) {
                    throw new AssertionError("Camera popup did not activate exactly its three attachment slots");
                }
                menu.setPopupState(new PopupStatePayload(menu.containerId, false, null, null, -1, 0, 0));
                if (!menu.isPopupOpen()) throw new AssertionError("Stale popup state replaced a newer state");

                menu.setPopupState(new PopupStatePayload(menu.containerId, true, UUID.randomUUID(),
                    UUID.randomUUID(), 1, 2, 2));
                if (!menu.isPopupOpen() || menu.popupPage() != 2
                        || java.util.stream.IntStream.range(0, VeiledInventoryMenu.POPUP_CAPACITY)
                            .anyMatch(index -> !menu.popupSlot(index).isActive())) {
                    throw new AssertionError("Folder popup did not activate its six visible page slots");
                }
                menu.setPopupState(new PopupStatePayload(menu.containerId, true, UUID.randomUUID(),
                    UUID.randomUUID(), 2, 0, 3));
                if (!menu.isPopupOpen() || java.util.stream.IntStream.range(0, 4)
                        .anyMatch(index -> !menu.popupSlot(index).isActive()) || menu.popupSlot(4).isActive()) {
                    throw new AssertionError("Camera case did not activate exactly its four camera slots");
                }

                var screen = new VeiledScreen(menu, client.player,
                    Component.translatable("screen.veiled.main"));
                client.gui.setScreen(screen);
                if (ItemPopupDefinition.forKind(ItemKind.CAMERA) == null
                        || ItemPopupDefinition.forKind(ItemKind.DOCUMENT_FOLDER) == null
                        || ItemPopupDefinition.forKind(ItemKind.CAMERA_CASE) == null) {
                    throw new AssertionError("Supported inventory items have no inline popup definition");
                }
                client.gui.setScreen(null);
                inventory.setItem(0, ItemStack.EMPTY);
                inventory.setItem(1, ItemStack.EMPTY);
                inventory.setItem(2, ItemStack.EMPTY);
            });
        }
    }
}
