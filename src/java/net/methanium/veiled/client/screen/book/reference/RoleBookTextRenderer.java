package net.methanium.veiled.client.screen.book.reference;

import java.util.List;

import net.minecraft.client.gui.Font;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.network.chat.Component;
import net.minecraft.util.FormattedCharSequence;

public final class RoleBookTextRenderer {
    private RoleBookTextRenderer() {}

    public static int drawWrapped(GuiGraphicsExtractor graphics, Font font, Component text, int x, int y, int width) {
        return drawLines(graphics, font, font.split(text, Math.max(1, width)), x, y);
    }

    public static int drawLines(GuiGraphicsExtractor graphics, Font font, List<FormattedCharSequence> lines, int x, int y) {
        var collector = graphics.textRenderer(GuiGraphicsExtractor.HoveredTextEffects.TOOLTIP_ONLY);
        for (var line : lines) {
            collector.accept(x, y, line);
            y += font.lineHeight;
        }
        return y;
    }
}
