package net.methanium.veiled.client.hud;

import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.network.chat.Component;

public final class VeiledNotificationRenderer {
    private VeiledNotificationRenderer() {}

    public static void render(GuiGraphicsExtractor graphics) {
        int y = graphics.guiHeight() / 2 - 40;
        switch (ClientUiState.currentNotice()) {
            case NoticeContent.Instruction instruction -> {
                int bottom = draw(graphics, instruction.title(), y, 0xFFFFFFFF);
                draw(graphics, instruction.subtitle(), bottom + 4, 0xFFDDDDDD);
            }
            case NoticeContent.Popup popup -> draw(graphics, popup.text(), y, 0xFFFFFFFF);
            case NoticeContent.Splash splash -> {
                int bottom = draw(graphics, splash.title(), y, 0xFFFFFFFF);
                draw(graphics, splash.subtitle(), bottom + 4, 0xFFDDDDDD);
            }
            case null -> {}
        }
        if (ClientUiState.errorCount() > 0 && Minecraft.getInstance().gui.screen() == null) {
            draw(graphics, Component.translatable("hud.veiled.notification.pending", ClientUiState.errorCount())
                .append(" ").append(net.methanium.veiled.client.VeiledKeyMappings.OPEN_ERRORS.getTranslatedKeyMessage()), 44, 0xFFFF8888);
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
