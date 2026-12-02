package net.methanium.veiled.client.screen.cartography.workspace;

import net.methanium.veiled.client.screen.*;

import net.methanium.veiled.map.cartography.model.*;
import net.methanium.veiled.client.screen.cartography.render.MapCanvasRenderer;

import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.gui.components.Button;
import net.minecraft.client.gui.components.Tooltip;
import net.minecraft.network.chat.Component;
import net.methanium.veiled.map.cartography.model.MapPoint;
import net.methanium.veiled.client.screen.cartography.workspace.MapCanvasToolController.Tool;

final class MapToolButton extends Button {
    private final Tool tool;
    private final boolean selected;
    MapToolButton(int x, int width, Tool tool, boolean selected, Runnable choose) {
        super(x, 32, width, 20, Component.translatable("screen.veiled.cartography." + tool.name().toLowerCase(java.util.Locale.ROOT)),
            ignored -> choose.run(), narration -> narration.get());
        this.tool = tool; this.selected = selected;
        String shortcut = switch (tool) { case SELECT -> "S"; case DRAW -> "P"; case ERASER -> "E"; case LINE -> "L"; case FILL -> "F"; case TEXT -> "T"; default -> ""; };
        setTooltip(Tooltip.create(getMessage().copy().append(shortcut.isEmpty() ? "" : " [" + shortcut + "]")));
    }
    @Override public void extractContents(GuiGraphicsExtractor graphics, int mouseX, int mouseY, float delta) {
        int color = selected ? 0xFFFFC37A : 0xFFDCCDA7;
        graphics.fill(getX(), getY(), getX() + getWidth(), getY() + getHeight(), selected ? 0xFF394E4A : isHoveredOrFocused() ? 0xFF3A4038 : 0xFF252D27);
        if (selected || isFocused()) graphics.outline(getX(), getY(), getWidth(), getHeight(), color);
        int x = getX() + (getWidth() - 14) / 2, y = getY() + 3;
        graphics.enableScissor(getX(), getY(), getX() + getWidth(), getY() + getHeight());
        switch (tool) {
            case SELECT -> { line(graphics, x + 2, y + 1, x + 2, y + 12, color); line(graphics, x + 2, y + 1, x + 11, y + 9, color); line(graphics, x + 2, y + 12, x + 6, y + 8, color); }
            case DRAW -> { line(graphics, x + 2, y + 12, x + 11, y + 3, color); line(graphics, x + 3, y + 12, x + 12, y + 3, color); }
            case ERASER -> { graphics.outline(x + 3, y + 4, 9, 7, color); graphics.fill(x + 3, y + 8, x + 7, y + 11, color); }
            case LINE -> line(graphics, x + 2, y + 12, x + 12, y + 2, color);
            case OUTLINE -> graphics.outline(x + 2, y + 3, 11, 9, color);
            case RECTANGLE -> graphics.fill(x + 2, y + 3, x + 13, y + 12, color);
            case FILL -> { graphics.outline(x + 2, y + 3, 8, 7, color); graphics.fill(x + 4, y + 7, x + 9, y + 10, color); line(graphics, x + 10, y + 6, x + 13, y + 11, color); }
            case TEXT -> graphics.text(Minecraft.getInstance().font, "T", x + 4, y + 3, color, false);
            case HOTSPOT -> { graphics.outline(x + 1, y + 3, 12, 9, color); graphics.fill(x + 6, y + 1, x + 8, y + 14, color); }
            case POLYGON -> { line(graphics, x + 2, y + 3, x + 11, y + 2, color); line(graphics, x + 11, y + 2, x + 13, y + 11, color); line(graphics, x + 13, y + 11, x + 3, y + 12, color); line(graphics, x + 3, y + 12, x + 2, y + 3, color); }
            case PAN -> { line(graphics, x + 1, y + 7, x + 13, y + 7, color); line(graphics, x + 7, y + 1, x + 7, y + 13, color); line(graphics, x + 1, y + 7, x + 4, y + 4, color); line(graphics, x + 13, y + 7, x + 10, y + 10, color); }
        }
        graphics.disableScissor();
    }
    private static void line(GuiGraphicsExtractor graphics, int x, int y, int endX, int endY, int color) {
        MapCanvasRenderer.line(graphics, new MapPoint(x, y), new MapPoint(endX, endY), color);
    }
}
