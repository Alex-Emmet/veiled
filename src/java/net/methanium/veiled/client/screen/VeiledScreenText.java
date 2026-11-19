package net.methanium.veiled.client.screen;

import net.minecraft.client.gui.Font;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.network.chat.Component;

public final class VeiledScreenText {
    private VeiledScreenText() {}

    public static void title(GuiGraphicsExtractor graphics, Font font, Component title, int screenWidth) {
        graphics.text(font, title, screenWidth / 2 - font.width(title) / 2, 12, 0xFFFFFFFF, true);
    }
}
