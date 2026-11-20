package net.methanium.veiled.client.screen.inventory;

import net.methanium.veiled.client.screen.*;

import net.methanium.veiled.game.items.item.model.*;
import net.methanium.veiled.server.item.inventory.*;

import java.util.ArrayList;
import java.util.List;
import net.minecraft.client.gui.Font;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.network.chat.Component;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.inventory.Slot;
import net.methanium.veiled.server.item.inventory.VeiledInventoryMenu;

final class ItemPopupPresenter {
    private Component popupFeedback;
    private int popupFeedbackTicks;

    void clearFeedback() { popupFeedback = null; popupFeedbackTicks = 0; }
    void reject(String translationKey) {
        popupFeedback = Component.translatable(translationKey);
        popupFeedbackTicks = Math.toIntExact(net.methanium.veiled.config.model.VeiledTicks.seconds(3));
    }
    void tick() { if (popupFeedbackTicks > 0 && --popupFeedbackTicks == 0) popupFeedback = null; }

    void extract(GuiGraphicsExtractor graphics, Font font, VeiledInventoryMenu menu, Player player,
            int width, int height, int leftPos, int topPos, int mouseX, int mouseY) {
        var definition = definition(menu);
        if (definition == null) return;
        ItemPopupLayout layout = layout(menu, player, width, height, definition);
        positionSlots(menu, leftPos, topPos, layout, definition);
        List<Boolean> emptyStorageCells = new ArrayList<>();
        for (var cell : definition.cells()) {
            if (cell instanceof ItemPopupDefinition.PopupCell.Storage) {
                emptyStorageCells.add(menu.popupSlot(emptyStorageCells.size()).getItem().isEmpty());
            }
        }
        ItemPopupRenderer.extract(graphics, layout, definition, emptyStorageCells);
        ItemPopupRenderer.extractTooltip(graphics, layout, definition, menu, mouseX, mouseY);
        String clip = switch (definition.itemKind()) {
            case TORN_PAGE -> "document.seal";
            case LAST_WILL -> "document.will";
            case CONTRACT -> "document.contract";
            case FINGERPRINT_POWDER -> "item.fingerprints";
            case CAMERA -> "camera.equipment";
            default -> null;
        };
        if (clip != null)
            net.methanium.veiled.client.onboarding.OnboardingExposure.participantTopic(net.minecraft.client.Minecraft.getInstance().gui.screen(),
                clip, menu.popupSourceItemId());
        if (definition.itemKind() == net.methanium.veiled.game.items.item.model.ItemKind.DOCUMENT_FOLDER) {
            graphics.text(font, Component.literal("‹"), layout.x() - 9, layout.y() + 7, 0xFFFFFFFF, false);
            graphics.text(font, Component.literal("›"), layout.x() + layout.width() + 2,
                layout.y() + 7, 0xFFFFFFFF, false);
            Component page = Component.translatable("screen.veiled.folder.page", menu.popupPage() + 1, 5);
            graphics.text(font, page, layout.x() + (layout.width() - font.width(page)) / 2,
                layout.y() - font.lineHeight - 1, 0xFFE4D7BA, true);
        }
        if (popupFeedback != null && popupFeedbackTicks > 0) {
            int availableWidth = Math.max(1, Math.min(200, width - 16));
            var lines = font.split(popupFeedback, availableWidth);
            int textX = Math.max(8, Math.min(layout.x(), width - availableWidth - 8));
            int textY = layout.y() - lines.size() * font.lineHeight - 4;
            if (definition.itemKind() == net.methanium.veiled.game.items.item.model.ItemKind.DOCUMENT_FOLDER) {
                textY -= font.lineHeight + 2;
            }
            if (textY < 4) textY = layout.y() + 26;
            for (var line : lines) {
                graphics.text(font, line, textX, textY, 0xFFFFAA66, true);
                textY += font.lineHeight;
            }
        }
    }

    ItemPopupDefinition definition(net.methanium.veiled.server.item.inventory.VeiledInventoryMenu menu) {
        if (!menu.isPopupOpen()) return null;
        int sourceSlot = menu.popupSourceMenuSlot();
        if (sourceSlot < 0 || sourceSlot >= menu.slots.size()) return null;
        return ItemPopupDefinition.forKind(net.methanium.veiled.item.VeiledItems.kind(menu.getSlot(sourceSlot).getItem().getItem()));
    }

    ItemPopupLayout layout(net.methanium.veiled.server.item.inventory.VeiledInventoryMenu menu, Player player, int width, int height, ItemPopupDefinition definition) {
        int sourceSlot = menu.popupSourceMenuSlot();
        return sourceSlot == net.methanium.veiled.server.item.inventory.VeiledInventoryMenu.OFFHAND_INDEX
            ? ItemPopupLayout.forOffhand(width, height, player.getMainArm(), definition.cells().size())
            : ItemPopupLayout.forHotbarSlot(width, height, sourceSlot, definition.cells().size());
    }

    void positionSlots(net.methanium.veiled.server.item.inventory.VeiledInventoryMenu menu, int leftPos, int topPos, ItemPopupLayout layout, ItemPopupDefinition definition) {
        int storageIndex = 0;
        for (var cell : definition.cells()) {
            if (!(cell instanceof ItemPopupDefinition.PopupCell.Storage)) continue;
            Slot slot = menu.popupSlot(storageIndex);
            ((SlotPositionAccess) slot).veiled$setPosition(layout.cellX(
                definition.cells().indexOf(cell)) + 2 - leftPos, layout.cellY() + 3 - topPos);
            storageIndex++;
        }
    }

    static boolean containsPopup(ItemPopupLayout layout, double x, double y) {
        return x >= layout.x() - 12 && x < layout.x() + layout.width() + 12
            && y >= layout.y() - 12 && y < layout.y() + 22;
    }

    static int popupPageDirection(ItemPopupLayout layout, double x, double y) {
        if (y < layout.y() || y >= layout.y() + 22) return 0;
        if (x >= layout.x() - 12 && x < layout.x()) return -1;
        if (x >= layout.x() + layout.width() && x < layout.x() + layout.width() + 12) return 1;
        return 0;
    }

    static int popupCellAt(ItemPopupLayout layout, double x, double y) {
        if (x < layout.x() + 1 || x >= layout.x() + layout.width() - 1
                || y < layout.y() || y >= layout.y() + 20) return -1;
        int index = (int) ((x - layout.x() - 1) / 20);
        return index >= 0 && index < layout.cellCount() ? index : -1;
    }

}
