package net.methanium.veiled.client.hud.ending;

import java.util.Locale;
import net.methanium.veiled.client.screen.recap.RecapTextRenderer;
import net.methanium.veiled.network.recap.MatchEndPayload;
import net.methanium.veiled.presentation.recap.model.MatchRecap;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.network.chat.Component;

public final class MatchEndHud {
    private static int scroll, maximumScroll, revealed;
    private static boolean follow = true;
    private MatchEndHud() {}

    public static boolean render(GuiGraphicsExtractor graphics, MatchEndPayload sample, MatchRecap recap) {
        var client = Minecraft.getInstance();
        var font = client.font;
        int y = line(graphics, Component.translatable("result.veiled.personal." + sample.personal().name().toLowerCase(Locale.ROOT)), 35);
        y = line(graphics, Component.translatable("result.veiled.winning." + sample.winningTeam().name().toLowerCase(Locale.ROOT)), y);
        if (recap == null) {
            line(graphics, Component.translatable("result.veiled.details_pending"), y + 6);
            return false;
        }
        if (sample.elapsedTicks() < sample.titleOffset()) return false;
        var renderer = new RecapTextRenderer(recap);
        boolean reducedMotion = net.methanium.veiled.client.recap.ClientMatchRecapStore.settings().reducedMotion();
        y = line(graphics, renderer.message(recap.story().title()), y + 6,
            revealColor(sample.elapsedTicks() - sample.titleOffset(), reducedMotion));
        int count = 0;
        if (sample.elapsedTicks() >= sample.firstEntryOffset()) {
            long reached = sample.entryGapTicks() == 0 ? Long.MAX_VALUE
                : (sample.elapsedTicks() - sample.firstEntryOffset()) / sample.entryGapTicks();
            count = reached >= sample.entryCount() - 1L ? sample.entryCount() : (int) reached + 1;
        }
        int top = y + 6, bottom = graphics.guiHeight() - 36;
        if (bottom <= top) return false;
        var lines = new java.util.ArrayList<net.minecraft.util.FormattedCharSequence>();
        var colors = new java.util.ArrayList<Integer>();
        for (int i = 0; i < count; i++) {
            var entryLines = font.split(renderer.message(recap.story().subtitles().get(i).message()),
                Math.max(1, graphics.guiWidth() - 32));
            int color = revealColor(sample.elapsedTicks() - sample.firstEntryOffset() - i * sample.entryGapTicks(), reducedMotion);
            lines.addAll(entryLines);
            entryLines.forEach(ignored -> colors.add(color));
        }
        maximumScroll = Math.max(0, lines.size() * font.lineHeight - (bottom - top));
        if (follow && count != revealed) scroll = maximumScroll;
        revealed = count;
        scroll = Math.clamp(scroll, 0, maximumScroll);
        graphics.enableScissor(0, top, graphics.guiWidth(), bottom);
        int entryY = top - scroll;
        for (int i = 0; i < lines.size(); i++) {
            var text = lines.get(i);
            graphics.text(font, text, (graphics.guiWidth() - font.width(text)) / 2, entryY, colors.get(i), true);
            entryY += font.lineHeight;
        }
        graphics.disableScissor();
        if (!sample.complete()) line(graphics, Component.translatable("result.veiled.complete_recap"), graphics.guiHeight() - 22);
        return sample.complete() && count == sample.entryCount() && maximumScroll == 0
            && client.getWindow().isFocused() && client.gui.screen() == null;
    }

    public static boolean scroll(double amount) {
        if (maximumScroll == 0) return false;
        scroll = Math.clamp(scroll - (int) Math.round(amount * Minecraft.getInstance().font.lineHeight * 3), 0, maximumScroll);
        follow = scroll == maximumScroll;
        return true;
    }

    public static void reset() { scroll = maximumScroll = revealed = 0; follow = true; }

    private static int revealColor(long elapsed, boolean reducedMotion) {
        int alpha = reducedMotion ? 255 : 204 + (int) (51 * Math.clamp(elapsed / 6.0, 0, 1));
        return alpha << 24 | 0xFFFFFF;
    }

    private static int line(GuiGraphicsExtractor graphics, Component text, int y) {
        return line(graphics, text, y, 0xFFFFFFFF);
    }

    private static int line(GuiGraphicsExtractor graphics, Component text, int y, int color) {
        var font = Minecraft.getInstance().font;
        for (var part : font.split(text, Math.max(1, graphics.guiWidth() - 32))) {
            graphics.text(font, part, (graphics.guiWidth() - font.width(part)) / 2, y, color, true);
            y += font.lineHeight;
        }
        return y;
    }
}
