package net.methanium.veiled.client.screen.inventory;

import net.methanium.veiled.client.screen.*;

import net.methanium.veiled.game.items.item.model.*;
import net.methanium.veiled.server.item.inventory.*;

import java.util.List;
import net.methanium.veiled.Veiled;
import net.methanium.veiled.game.items.item.definitions.ItemContainerService.ItemCategory;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.renderer.RenderPipelines;
import net.minecraft.resources.Identifier;
import net.minecraft.client.Minecraft;
import net.minecraft.network.chat.Component;

public final class ItemPopupRenderer {
    private static final java.util.LinkedHashMap<java.util.UUID,
        net.methanium.veiled.network.payload.inventory.CameraAttachmentInfoPayload> CAMERA_INFO = new java.util.LinkedHashMap<>();
    private static final Identifier LEFT = Veiled.id("ui/item_popup/left");
    private static final Identifier MIDDLE = Veiled.id("ui/item_popup/middle");
    private static final Identifier RIGHT = Veiled.id("ui/item_popup/right");
    private static final Identifier ARROW = Veiled.id("ui/item_popup/arrow");

    private ItemPopupRenderer() {}

    public static void updateCameraInfo(
            net.methanium.veiled.network.payload.inventory.CameraAttachmentInfoPayload payload) {
        CAMERA_INFO.put(payload.cameraId(), payload);
        while (CAMERA_INFO.size() > 64) CAMERA_INFO.remove(CAMERA_INFO.keySet().iterator().next());
    }

    public static void extractTooltip(GuiGraphicsExtractor graphics, ItemPopupLayout layout,
            ItemPopupDefinition definition, net.methanium.veiled.server.item.inventory.VeiledInventoryMenu menu,
            int mouseX, int mouseY) {
        int cell = ItemPopupPresenter.popupCellAt(layout, mouseX, mouseY);
        if (cell >= 0 && definition.cells().get(cell) instanceof ItemPopupDefinition.PopupCell.Action action
                && action.actionId().equals("read_document")) {
            graphics.setTooltipForNextFrame(Minecraft.getInstance().font, Component.translatable("document.veiled.read.action"), mouseX, mouseY);
            return;
        }
        if (definition.itemKind() != net.methanium.veiled.game.items.item.model.ItemKind.CAMERA) return;
        var cameraId = menu.popupSourceItemId();
        var info = cameraId == null ? null : CAMERA_INFO.get(cameraId);
        int storageIndex = 0;
        for (int cellIndex = 0; cellIndex < definition.cells().size(); cellIndex++) {
            if (!(definition.cells().get(cellIndex) instanceof ItemPopupDefinition.PopupCell.Storage storage)) continue;
            int x = layout.cellX(cellIndex) + 2;
            int y = layout.cellY() + 3;
            var stack = menu.popupSlot(storageIndex++).getItem();
            if (mouseX < x || mouseX >= x + 16 || mouseY < y || mouseY >= y + 16) continue;
            Component tooltip;
            if (stack.isEmpty()) {
                tooltip = Component.translatable(switch (storage.category()) {
                    case LENS -> "screen.veiled.camera.popup.accepts_lens";
                    case FILM -> "screen.veiled.camera.popup.accepts_film";
                    case FLASHBULB -> "screen.veiled.camera.popup.accepts_flash";
                    default -> "screen.veiled.camera.popup.empty";
                });
            } else {
                tooltip = stack.getHoverName();
                if (info != null) {
                    Component state = switch (storage.category()) {
                        case LENS -> info.lensMinimumMm() > 0
                            ? Component.translatable("screen.veiled.camera.popup.focal_range",
                                info.lensMinimumMm(), info.lensMaximumMm()) : Component.empty();
                        case FILM -> info.remainingExposures() >= 0
                            ? Component.translatable("screen.veiled.camera.popup.film_state", info.filmType(),
                                info.remainingExposures()) : Component.empty();
                        case FLASHBULB -> info.flashInstalled()
                            ? Component.translatable("screen.veiled.camera.popup.flash_installed") : Component.empty();
                        default -> Component.empty();
                    };
                    if (!state.getString().isEmpty()) tooltip = tooltip.copy().append("\n").append(state);
                }
            }
            graphics.setTooltipForNextFrame(Minecraft.getInstance().font, tooltip, mouseX, mouseY);
            return;
        }
    }

    public static void extract(GuiGraphicsExtractor graphics, ItemPopupLayout layout,
            ItemPopupDefinition definition, List<Boolean> emptyStorageCells) {
        graphics.blitSprite(RenderPipelines.GUI_TEXTURED, LEFT, layout.x(), layout.y(), 1, 22);
        for (int index = 0; index < layout.cellCount(); index++) {
            graphics.blitSprite(RenderPipelines.GUI_TEXTURED, MIDDLE, layout.cellX(index), layout.y(), 20, 22);
        }
        graphics.blitSprite(RenderPipelines.GUI_TEXTURED, RIGHT, layout.x() + layout.width() - 1, layout.y(), 1, 22);
        graphics.blitSprite(RenderPipelines.GUI_TEXTURED, ARROW, layout.arrowX(), layout.arrowY(), 8, 6);

        int storageIndex = 0;
        for (int index = 0; index < definition.cells().size(); index++) {
            var cell = definition.cells().get(index);
            if (cell instanceof ItemPopupDefinition.PopupCell.Storage storage) {
                boolean empty = storageIndex < emptyStorageCells.size() && emptyStorageCells.get(storageIndex++);
                if (empty) {
                    Identifier placeholder = placeholder(storage.category());
                    graphics.blitSprite(RenderPipelines.GUI_TEXTURED, placeholder,
                        layout.cellX(index) + 2, layout.cellY() + 3, 16, 16);
                }
            } else if (cell instanceof ItemPopupDefinition.PopupCell.Action action) {
                String label = switch (action.actionId()) {
                    case "make_letter" -> "L";
                    case "make_contract" -> "C";
                    case "make_will" -> "W";
                    case "send_letter" -> "S";
                    case "sign_contract" -> "✎";
                    case "register_will" -> "R";
                    case "open_notebook" -> "N";
                    case "read_document" -> "▤";
                    default -> "?";
                };
                var font = Minecraft.getInstance().font;
                graphics.text(font, Component.literal(label), layout.cellX(index) + 7,
                    layout.cellY() + 7, 0xFFFFFFFF, true);
            }
        }
    }

    private static Identifier placeholder(ItemCategory category) {
        return Veiled.id("ui/item_popup/slots/" + switch (category) {
            case FILM -> "film";
            case LENS -> "lens";
            case FLASHBULB -> "flashbulb";
            case PAPER -> "paper";
            case CAMERA -> "camera";
        });
    }
}
