package net.methanium.veiled.client.screen.setup.room;

import net.methanium.veiled.client.screen.widgets.UiRect;

/** The open book fills the window. Larger windows gain rows, not larger text. */
public record BookLayout(UiRect book, UiRect left, UiRect right, boolean compact) {
    static final int TOP = 18;
    private static final int MAX_WIDTH = 960, MAX_HEIGHT = 560;

    static BookLayout measure(int width, int height) {
        boolean compact = width < 400;
        int side = compact ? 2 : 34;
        int bookWidth = Math.max(64, Math.min(MAX_WIDTH, width - side * 2)) & ~1;
        int bookHeight = Math.max(64, Math.min(MAX_HEIGHT, height - TOP - 2));
        int left = (width - bookWidth) / 2;
        int top = TOP + Math.max(0, (height - TOP - 2 - bookHeight) / 2);
        var book = new UiRect(left, top, left + bookWidth, top + bookHeight);

        int center = left + bookWidth / 2, outer = compact ? 18 : 24, inner = compact ? 12 : 17;
        int contentTop = top + (compact ? 19 : 20), contentBottom = book.bottom() - (compact ? 19 : 22);
        return new BookLayout(book, new UiRect(left + outer, contentTop, center - inner, contentBottom),
            new UiRect(center + inner, contentTop, book.right() - outer, contentBottom), compact);
    }

    /** Where the page arrows start. */
    public static int footer(UiRect page) { return page.bottom() - BookUi.ARROW; }
}
