package net.methanium.veiled.client.screen.book.workspace;
import net.methanium.veiled.client.screen.book.render.RoleBookRenderer;

import net.methanium.veiled.client.screen.*;

import net.methanium.veiled.client.screen.widgets.UiRect;
import net.methanium.veiled.client.screen.inventory.HotbarInventoryScreen;

final class RoleBookLayout {
    static final int SCREEN_MARGIN = 8;
    static final int PAGE_BUTTON_SIZE = 16;
    static final int HOTBAR_GAP = 8;
    static final int MARKER_GAP = 4;

    record Layout(UiRect book, UiRect leftPage, UiRect rightPage, UiRect leftBody, UiRect rightBody, UiRect letterArea) {
        UiRect navigation(UiRect page, boolean next) {
            int x = next ? page.right() - PAGE_BUTTON_SIZE : page.left();
            return new UiRect(x, page.bottom() - PAGE_BUTTON_SIZE, x + PAGE_BUTTON_SIZE, page.bottom());
        }
    }

    private RoleBookLayout() {}

    static Layout calculate(int screenWidth, int screenHeight) {
        int contentTop = SCREEN_MARGIN + RoleBookMarkerRenderer.TOP_RENDER_OVERHANG + MARKER_GAP;
        int contentBottom = Math.max(contentTop + 1, HotbarInventoryScreen.chromeBounds(screenWidth, screenHeight, net.minecraft.world.entity.HumanoidArm.RIGHT).top() - HOTBAR_GAP);
        return calculateWithBottom(screenWidth, contentTop, contentBottom, false);
    }

    static Layout calculateInBody(int screenWidth, int bodyHeight) {
        int contentTop = SCREEN_MARGIN + RoleBookMarkerRenderer.TOP_RENDER_OVERHANG + MARKER_GAP;
        return calculateWithBottom(screenWidth, contentTop, Math.max(contentTop + 1, bodyHeight - SCREEN_MARGIN), true);
    }

    private static Layout calculateWithBottom(int screenWidth, int contentTop, int contentBottom, boolean embedded) {
        int availableWidth = Math.max(1, screenWidth / 2 - SCREEN_MARGIN * 2);
        int availableHeight = Math.max(1, contentBottom - contentTop);
        int bookWidth = availableWidth;
        int bookHeight = Math.round(bookWidth * 3.0f / 4.0f);
        if (bookHeight > availableHeight) {
            bookHeight = availableHeight;
            bookWidth = Math.min(availableWidth, Math.round(bookHeight * 4.0f / 3.0f));
        }

        // An even width keeps the 16-pixel spine centered on integer coordinates.
        if ((bookWidth & 1) != 0 && bookWidth > 1) bookWidth--;
        bookHeight = Math.min(availableHeight, Math.round(bookWidth * 3.0f / 4.0f));

        int x = SCREEN_MARGIN + (availableWidth - bookWidth) / 2;
        int y = contentTop + (availableHeight - bookHeight) / 2;
        UiRect book = new UiRect(x, y, x + bookWidth, y + bookHeight);
        int center = x + bookWidth / 2;
        int inset = RoleBookRenderer.PATCH_SIZE + (embedded ? 0 : SCREEN_MARGIN / 2);
        int gutter = RoleBookRenderer.PATCH_SIZE / 2 + (embedded ? 2 : SCREEN_MARGIN / 2);
        UiRect leftPage = new UiRect(x + inset, y + inset, center - gutter, book.bottom() - inset);
        UiRect rightPage = new UiRect(center + gutter, y + inset, book.right() - inset, book.bottom() - inset);
        int bodyTop = y + Math.max(inset, RoleBookMarkerRenderer.SELECTED_OVERLAP + SCREEN_MARGIN / 2);
        UiRect leftBody = new UiRect(leftPage.left(), bodyTop, leftPage.right(), leftPage.bottom() - PAGE_BUTTON_SIZE);
        UiRect rightBody = new UiRect(rightPage.left(), bodyTop, rightPage.right(), rightPage.bottom() - PAGE_BUTTON_SIZE);
        UiRect letterArea = new UiRect(screenWidth / 2 + SCREEN_MARGIN, SCREEN_MARGIN,
            screenWidth - SCREEN_MARGIN, contentBottom);
        return new Layout(book, leftPage, rightPage, leftBody, rightBody, letterArea);
    }
}
