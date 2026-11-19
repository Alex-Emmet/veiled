package net.methanium.veiled.client.screen.inventory;

import net.methanium.veiled.client.screen.*;
import net.methanium.veiled.client.screen.diagram.DiagramViewport;

import net.methanium.veiled.client.screen.widgets.UiRect;
import net.methanium.veiled.client.screen.inventory.HotbarLayout;

record VeiledScreenLayout(UiRect bookAndLettersButton, UiRect actionRail, UiRect rolePicker, DiagramViewport diagram,
        boolean compact, boolean rolePickerOpen) {
    private static final int MARGIN = 8;
    private static final int HEADER_BOTTOM = 48;
    private static final int BOOK_BUTTON_WIDTH = 48;
    private static final int BOOK_BUTTON_HEIGHT = 32;
    private static final int ROLE_PICKER_WIDTH = 149;
    private static final int LEFT_UTILITY_WIDTH = ROLE_PICKER_WIDTH;
    private static final int ROLE_PICKER_GAP = 8;

    static VeiledScreenLayout calculate(int width, int height, boolean rolePickerOpen) {
        return calculate(width, height, rolePickerOpen, false);
    }

    static VeiledScreenLayout calculate(int width, int height, boolean rolePickerOpen, boolean actionActive) {
        UiRect bookAndLetters = bookButton(width);
        int expandedLeft = MARGIN + LEFT_UTILITY_WIDTH + ROLE_PICKER_GAP;
        boolean compact = width - expandedLeft * 2 < 160;
        UiRect actionRail = new UiRect(MARGIN, HEADER_BOTTOM + 4,
            MARGIN + (compact ? VeiledActionLayout.CONTEXT_WIDTH : LEFT_UTILITY_WIDTH),
            compact ? HEADER_BOTTOM + 24 : HotbarLayout.chromeTop(height) - MARGIN);
        int pickerLeft = width - MARGIN - ROLE_PICKER_WIDTH;
        UiRect picker = new UiRect(pickerLeft, HEADER_BOTTOM, width - MARGIN, height - HEADER_BOTTOM);
        int safeLeft = compact ? MARGIN : expandedLeft;
        int left = Math.min(safeLeft, Math.max(0, width / 2 - 1));
        int top = Math.min(HEADER_BOTTOM, Math.max(0, height / 2 - 1));
        return new VeiledScreenLayout(bookAndLetters, actionRail, picker,
            new DiagramViewport(left, top, width - left, height - top), compact, rolePickerOpen);
    }

    private static UiRect bookButton(int width) {
        int leftAreaWidth = width / 2 - MARGIN;
        int x = MARGIN + (leftAreaWidth - BOOK_BUTTON_WIDTH) / 2;
        return new UiRect(x, MARGIN, x + BOOK_BUTTON_WIDTH, MARGIN + BOOK_BUTTON_HEIGHT);
    }

    boolean isDiagramInteractionPoint(double x, double y) {
        return diagram.contains(x, y) && !actionRail.contains(x, y)
            && !(rolePickerOpen && rolePicker.contains(x, y));
    }
}
