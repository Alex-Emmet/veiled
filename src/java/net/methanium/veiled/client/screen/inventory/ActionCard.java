package net.methanium.veiled.client.screen.inventory;

import net.methanium.veiled.client.screen.widgets.UiRect;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.Font;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.renderer.RenderPipelines;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.Identifier;

/** A wooden tile for one action: icon, name and where it stands. */
final class ActionCard extends ActionButton {
    private static final int CREAM = 0xFFF3E3C3, USED = 0xFFA08A6C;
    private final Identifier icon;
    private final Component status;
    private final int color, faceWidth;
    private final boolean open, ticked;

    ActionCard(UiRect bounds, ActionButtonSpec spec, Identifier icon, Component status, int color, boolean open, boolean ticked, int faceWidth, OnPress press) {
        super(bounds, spec, spec.label(), icon, press);
        this.icon = icon;
        this.status = status;
        this.color = color;
        this.open = open;
        this.ticked = ticked;
        this.faceWidth = faceWidth;
    }

    static String fit(Font font, Component text, int width) {
        String full = text.getString();
        return font.width(full) <= width ? full : font.plainSubstrByWidth(full, width - font.width("…")) + "…";
    }
    /** Lower cards move their rows up rather than lose one. */
    static int statusTop(int height) { return Math.max(25, height - 12); }
    /** Where the status starts, including the face in front of it. */
    int statusLeft(Font font) {
        return getX() + (getWidth() - font.width(fit(font, status, getWidth() - 6 - faceWidth)) - faceWidth) / 2;
    }

    @Override public void extractContents(GuiGraphicsExtractor graphics, int mouseX, int mouseY, float delta) {
        int left = getX(), top = getY(), right = getRight(), bottom = getBottom();
        boolean pointed = active && isHoveredOrFocused(), bright = active || ticked;
        if (open || pointed) graphics.outline(left - 1, top - 1, getWidth() + 2, getHeight() + 2, open ? CREAM : 0xFFB9A184);
        graphics.fill(left, top, right, bottom, 0xFF0C0703);
        graphics.fill(left + 1, top + 1, right - 1, bottom - 1, open ? 0xFF8A6238 : bright ? 0xFF6B4826 : 0xFF2A180B);
        graphics.fill(left + 2, top + 2, right - 1, bottom - 1, open ? 0xFF573A1E : pointed ? 0xFF4C311A : bright ? 0xFF402814 : 0xFF20120A);
        if (bright) graphics.fill(left + 2, bottom - 3, right - 2, bottom - 1, 0xFF1C0F06);

        graphics.blit(RenderPipelines.GUI_TEXTURED, icon, left + getWidth() / 2 - 9, top + Math.max(1, getHeight() - 38) - 3, 0, 0, 18, 18, 18, 18, bright ? 0xFFFFFFFF : 0x66FFFFFF);
        var font = Minecraft.getInstance().font;
        String name = fit(font, getMessage(), getWidth() - 6);
        graphics.text(font, name, left + (getWidth() - font.width(name)) / 2, top + Math.max(15, getHeight() - 22), bright ? CREAM : USED, true);
        graphics.text(font, fit(font, status, getWidth() - 6 - faceWidth), statusLeft(font) + faceWidth, top + statusTop(getHeight()), bright ? color : USED, true);
        if (!ticked) return;
        int[] rows = {3, 4, 5, 4, 3, 2, 1};
        for (int i = 0; i < rows.length; i++) {
            graphics.fill(right - 11 + i + 1, top + 3 + rows[i] + 1, right - 10 + i + 1, top + 5 + rows[i] + 1, 0xFF140B05);
            graphics.fill(right - 11 + i, top + 3 + rows[i], right - 10 + i, top + 5 + rows[i], 0xFF8EE07A);
        }
    }
}
