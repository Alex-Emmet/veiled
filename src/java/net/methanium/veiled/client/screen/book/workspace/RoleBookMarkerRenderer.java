package net.methanium.veiled.client.screen.book.workspace;

import net.methanium.veiled.client.screen.*;

import net.methanium.veiled.client.screen.widgets.UiRect;

import java.util.Locale;

import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.renderer.RenderPipelines;
import net.minecraft.resources.Identifier;

final class RoleBookMarkerRenderer {
    static final int WIDTH = 16;
    static final int HEIGHT = 32;
    static final int IDLE_VISIBLE_HEIGHT = 16;
    static final int OUTSIDE_BOOK = 9;
    static final int HOVER_OUTSET = 1;
    static final int TOP_RENDER_OVERHANG = OUTSIDE_BOOK + HOVER_OUTSET;
    static final int SELECTED_OVERLAP = HEIGHT - OUTSIDE_BOOK;

    void extract(GuiGraphicsExtractor graphics, UiRect book, RoleBookSection selected, int mouseX, int mouseY) {
        RoleBookSection[] chapters = RoleBookSection.values();
        for (int index = 0; index < chapters.length; index++) {
            var chapter = chapters[index];
            var bounds = bounds(book, index, chapter == selected);
            boolean hovered = bounds.contains(mouseX, mouseY);
            String suffix = hovered ? (chapter == selected ? "_highlighted_full" : "_highlighted_upper") : "";
            Identifier texture = Identifier.fromNamespaceAndPath("veiled", "textures/gui/sprites/ui/page_markers/"
                + chapter.name().toLowerCase(Locale.ROOT) + suffix + ".png");
            int width = hovered ? WIDTH + 2 : WIDTH;
            int height = bounds.height() + (hovered ? (chapter == selected ? 2 : 1) : 0);
            int offset = hovered ? HOVER_OUTSET : 0;
            graphics.blit(RenderPipelines.GUI_TEXTURED, texture, bounds.left() - offset, bounds.top() - offset, 0, 0,
                width, height, width, height, width, hovered ? height : HEIGHT, 0xFFFFFFFF);
        }
    }

    UiRect bounds(UiRect book, int index, boolean selected) {
        int pageWidth = book.width() / 2;
        int x = book.left() + index / 3 * pageWidth + pageWidth * (2 * (index % 3) + 1) / 6 - WIDTH / 2;
        int y = book.top() - OUTSIDE_BOOK;
        return new UiRect(x, y, x + WIDTH, y + (selected ? HEIGHT : IDLE_VISIBLE_HEIGHT));
    }

    RoleBookSection at(UiRect book, RoleBookSection selected, double mouseX, double mouseY) {
        var chapters = RoleBookSection.values();
        for (int index = 0; index < chapters.length; index++) {
            if (bounds(book, index, chapters[index] == selected).contains(mouseX, mouseY)) return chapters[index];
        }
        return null;
    }
}
