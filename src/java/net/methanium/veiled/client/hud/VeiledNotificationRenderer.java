package net.methanium.veiled.client.hud;

import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.network.chat.Component;

public final class VeiledNotificationRenderer {
    private VeiledNotificationRenderer() {}

    public static void render(GuiGraphicsExtractor graphics) {
        int y = graphics.guiHeight() / 2 - 40;
        y = draw(graphics, ClientUiState.popupText(), y, 0xFFFFFFFF);
        y = draw(graphics, ClientUiState.splashTitle(), y + 6, 0xFFFFFFFF);
        draw(graphics, ClientUiState.splashSubtitle(), y + 4, 0xFFDDDDDD);
        if (ClientUiState.errorCount() > 0 && Minecraft.getInstance().gui.screen() == null) {
            draw(graphics, Component.translatable("hud.veiled.notification.pending", ClientUiState.errorCount())
                .append(" ").append(net.methanium.veiled.client.VeiledKeyMappings.OPEN_ERRORS.getTranslatedKeyMessage()), 8, 0xFFFF8888);
        }
    }

    private static int draw(GuiGraphicsExtractor graphics, Component text, int y, int color) {
        if (text == null || text.getString().isBlank()) return y;
        var font = Minecraft.getInstance().font;
        var lines = font.split(text, Math.max(1, Math.min(420, graphics.guiWidth() - 32)));
        for (var line : lines) {
            int x = (graphics.guiWidth() - font.width(line)) / 2;
            graphics.fill(x - 6, y - 3, x + font.width(line) + 6, y + font.lineHeight + 3, 0xC0000000);
            graphics.text(font, line, x, y, color, true);
            y += font.lineHeight + 3;
        }
        return y;
    }
}
