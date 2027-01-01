package net.methanium.veiled.client.screen.inventory;

import net.methanium.veiled.client.screen.diagram.DiagramViewport;
import net.methanium.veiled.client.screen.diagram.PlayerDiagramLayout;
import net.methanium.veiled.client.screen.widgets.UiRect;

/** Fixed areas of the seating screen. Rows are missing when the table is too small for action cards. */
record VeiledScreenLayout(UiRect bookAndLettersButton, DiagramViewport diagram, UiRect table, UiRect actions, TableRows rows, boolean compact) {
    private static final int MARGIN = 8;
    private static final int BOOK_BUTTON_WIDTH = 48;
    private static final int BOOK_BUTTON_HEIGHT = 32;

    static VeiledScreenLayout calculate(int width, int height, int seatCount) {
        var viewport = new DiagramViewport(0, MARGIN, width, Math.max(MARGIN + 1, HotbarLayout.chromeTop(height)));
        var table = PlayerDiagramLayout.table(viewport, seatCount);
        var content = PlayerDiagramLayout.tableContent(table);
        boolean compact = content.width() < 120 || content.height() < 58;
        var actions = compact ? new UiRect(MARGIN, MARGIN + BOOK_BUTTON_HEIGHT + 4, MARGIN + 72, MARGIN + BOOK_BUTTON_HEIGHT + 24) : content;
        return new VeiledScreenLayout(new UiRect(MARGIN, MARGIN, MARGIN + BOOK_BUTTON_WIDTH, MARGIN + BOOK_BUTTON_HEIGHT),
            viewport, table, actions, TableRows.fit(table), compact);
    }

    boolean isDiagramInteractionPoint(double x, double y) {
        return diagram.contains(x, y) && !actions.contains(x, y);
    }
}

/** One centered stack that follows the oval: title, three lines, three cards and a row of buttons. */
record TableRows(UiRect table, int title, int lines, int cards, int cardHeight, int foot, int cardWidth) {
    static final int CARDS = 3, CARD_GAP = 5, FOOT_HEIGHT = 14;
    private static final int HEIGHT = 139, LEAST_HEIGHT = 126, LEAST_WIDTH = 268;

    static TableRows fit(UiRect table) {
        if (table.height() < LEAST_HEIGHT || table.width() < LEAST_WIDTH) return null;
        int missing = Math.max(0, HEIGHT - table.height()), margin = Math.min(3, missing), card = Math.min(7, missing - margin);
        int title = table.top() + Math.max(0, table.height() - HEIGHT) / 2 + 15 - margin;
        return new TableRows(table, title, title + 13, title + 46, 43 - card, title + 94 - card, Math.min(110, (table.width() - 60) / CARDS));
    }

    int center() { return (table.left() + table.right()) / 2; }
    int cardLeft(int index) { return center() - (CARDS * cardWidth + (CARDS - 1) * CARD_GAP) / 2 + index * (cardWidth + CARD_GAP); }
    UiRect row(int top, int height) {
        int reach = PlayerDiagramLayout.tableReach(table, top, top + height);
        return new UiRect(center() - reach, top, center() + reach, top + height);
    }
}
