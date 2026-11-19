package net.methanium.veiled.client.screen.cartography.viewer;

import net.methanium.veiled.client.screen.*;

import net.methanium.veiled.client.screen.widgets.UiRect;

public record CartographyViewerLayout(UiRect window, UiRect paper, UiRect viewport, UiRect pages) {
    public static CartographyViewerLayout computeInBody(int width, int height, boolean showPages) {
        int left = 8, top = 8;
        int right = Math.max(left, width - 8), bottom = Math.max(top, height - 8);
        UiRect window = new UiRect(left, top, right, bottom);
        int sidebarWidth = Math.min(150, window.width() / 3);
        UiRect pages = showPages ? new UiRect(left + 8, top + 30, left + 8 + sidebarWidth, bottom - 30) : null;
        UiRect viewport = showPages ? new UiRect(pages.right() + 4, top, right, bottom) : window;
        return new CartographyViewerLayout(window, window, viewport, pages);
    }
    public static CartographyViewerLayout compute(int screenWidth, int screenHeight, int pageWidth, int pageHeight, boolean showPages) {
        double scale = Math.min(Math.max(32, screenWidth - 16) / (double) pageWidth,
            Math.max(32, screenHeight - 16) / (double) pageHeight);
        int windowWidth = Math.max(32, (int) Math.floor(pageWidth * scale));
        int windowHeight = Math.max(32, (int) Math.floor(pageHeight * scale));
        int left = (screenWidth - windowWidth) / 2, top = (screenHeight - windowHeight) / 2;
        UiRect window = new UiRect(left, top, left + windowWidth, top + windowHeight);
        int sidebarWidth = Math.min(150, windowWidth / 3);
        UiRect pages = showPages ? new UiRect(left + 8, top + 30, left + 8 + sidebarWidth, top + windowHeight - 30) : null;
        return new CartographyViewerLayout(window, window, window, pages);
    }
}
