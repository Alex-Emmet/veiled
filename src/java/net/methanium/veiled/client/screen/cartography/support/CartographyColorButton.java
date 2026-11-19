package net.methanium.veiled.client.screen.cartography.support;

import net.methanium.veiled.client.screen.*;

import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.gui.components.Button;
import net.minecraft.client.gui.components.Tooltip;
import net.minecraft.network.chat.Component;

public final class CartographyColorButton extends Button {
    private final int color;

    public CartographyColorButton(int x, int y, int width, int color, Component label, Runnable onPress) {
        super(x, y, width, 20, label, ignored -> onPress.run(), narration -> narration.get());
        this.color = color | 0xFF000000;
        setTooltip(Tooltip.create(label.copy().append(" #%06X".formatted(color & 0xFFFFFF))));
    }

    @Override
    public void extractContents(GuiGraphicsExtractor graphics, int mouseX, int mouseY, float delta) {
        int x = getX();
        int y = getY();
        graphics.fill(x, y, x + getWidth(), y + getHeight(),
            isHoveredOrFocused() ? 0xFF3A4038 : 0xFF252D27);
        if (isHoveredOrFocused()) graphics.outline(x, y, getWidth(), getHeight(), 0xFFDCCDA7);
        graphics.fill(x + 4, y + 4, x + 20, y + 16, color);
        graphics.outline(x + 3, y + 3, 18, 14, 0xFFDCCDA7);
        var font = Minecraft.getInstance().font;
        String caption = font.plainSubstrByWidth(getMessage().getString()
            + " #%06X".formatted(color & 0xFFFFFF), Math.max(0, getWidth() - 30));
        graphics.text(font, caption, x + 26, y + 6, 0xFFE0E0E0, false);
    }
}
