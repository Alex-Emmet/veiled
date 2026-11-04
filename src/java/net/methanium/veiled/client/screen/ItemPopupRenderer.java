package net.methanium.veiled.client.screen;

import java.util.List;
import net.methanium.veiled.Veiled;
import net.methanium.veiled.game.item.ItemContainerService.ItemCategory;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.renderer.RenderPipelines;
import net.minecraft.resources.Identifier;
import net.minecraft.client.Minecraft;
import net.minecraft.network.chat.Component;

public final class ItemPopupRenderer {
    private static final Identifier LEFT = Veiled.id("ui/item_popup/left");
    private static final Identifier MIDDLE = Veiled.id("ui/item_popup/middle");
    private static final Identifier RIGHT = Veiled.id("ui/item_popup/right");
    private static final Identifier ARROW = Veiled.id("ui/item_popup/arrow");

    private ItemPopupRenderer() {}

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
                    case "develop_photo" -> "D";
                    case "open_notebook" -> "N";
                    case "view_photograph" -> "P";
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
        });
    }
}
