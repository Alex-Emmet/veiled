package net.methanium.veiled.client.screen.inventory;

import net.methanium.veiled.client.screen.diagram.DiagramViewport;
import net.methanium.veiled.client.screen.diagram.PlayerDiagramLayout;
import net.methanium.veiled.client.screen.widgets.UiRect;

/** Splits the table into fixed areas. A split table keeps player notes beside the actions. */
record VeiledScreenLayout(UiRect bookAndLettersButton, DiagramViewport diagram, UiRect table, UiRect actions, UiRect notes,
        boolean split, boolean compact) {
    private static final int MARGIN = 8;
    private static final int BOOK_BUTTON_WIDTH = 48;
    private static final int BOOK_BUTTON_HEIGHT = 32;
    private static final int SPLIT_WIDTH = 320;
    private static final int SPLIT_GAP = 10;

    static VeiledScreenLayout calculate(int width, int height) {
        var viewport = new DiagramViewport(0, MARGIN, width, Math.max(MARGIN + 1, HotbarLayout.chromeTop(height)));
        var table = PlayerDiagramLayout.tableContent(viewport);
        boolean compact = table.width() < 120 || table.height() < 58;
        boolean split = table.width() >= SPLIT_WIDTH;
        int center = (table.left() + table.right()) / 2;
        var actions = compact ? new UiRect(MARGIN, MARGIN + BOOK_BUTTON_HEIGHT + 4, MARGIN + 72, MARGIN + BOOK_BUTTON_HEIGHT + 24)
            : split ? new UiRect(table.left(), table.top(), center - SPLIT_GAP, table.bottom()) : table;
        var notes = split ? new UiRect(center + SPLIT_GAP, table.top(), table.right(), table.bottom()) : table;
        return new VeiledScreenLayout(new UiRect(MARGIN, MARGIN, MARGIN + BOOK_BUTTON_WIDTH, MARGIN + BOOK_BUTTON_HEIGHT),
            viewport, table, actions, notes, split, compact);
    }

    boolean isDiagramInteractionPoint(double x, double y) {
        return diagram.contains(x, y) && !actions.contains(x, y);
    }
}
