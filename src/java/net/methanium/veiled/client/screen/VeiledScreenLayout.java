package net.methanium.veiled.client.screen;

record VeiledScreenLayout(UiRect bookAndLettersButton, UiRect actionRail, UiRect rolePicker, DiagramViewport diagram) {
    private static final int MARGIN = 8;
    private static final int HEADER_BOTTOM = 48;
    private static final int LEFT_UTILITY_WIDTH = 80;
    private static final int BOOK_BUTTON_WIDTH = 48;
    private static final int BOOK_BUTTON_HEIGHT = 32;
    private static final int ROLE_PICKER_WIDTH = 124;
    private static final int ROLE_PICKER_GAP = 8;

    static VeiledScreenLayout calculate(int width, int height, boolean rolePickerOpen) {
        return calculate(width, height, rolePickerOpen, false);
    }

    static VeiledScreenLayout calculate(int width, int height, boolean rolePickerOpen, boolean actionActive) {
        UiRect bookAndLetters = bookButton(width);
        UiRect actionRail = new UiRect(MARGIN, HEADER_BOTTOM + 4, MARGIN + LEFT_UTILITY_WIDTH,
            HotbarLayout.chromeTop(height) - MARGIN);
        int pickerLeft = width - MARGIN - ROLE_PICKER_WIDTH;
        int diagramTop = HEADER_BOTTOM + (actionActive ? (height < 300 ? 56 : 76) : 0);
        int diagramBottom = height - HEADER_BOTTOM;
        UiRect picker = new UiRect(pickerLeft, diagramTop, width - MARGIN, diagramBottom);
        int diagramRight = rolePickerOpen ? pickerLeft - ROLE_PICKER_GAP : width - MARGIN;
        diagramRight = Math.max(MARGIN + 1, diagramRight);
        return new VeiledScreenLayout(bookAndLetters, actionRail, picker,
            new DiagramViewport(actionRail.right() + ROLE_PICKER_GAP, diagramTop, diagramRight, diagramBottom));
    }

    UiRect instructionPanel(int width) {
        return new UiRect(actionRail.right() + 6, HEADER_BOTTOM, width - MARGIN, diagram.top() - 4);
    }

    private static UiRect bookButton(int width) {
        int leftAreaWidth = width / 2 - MARGIN;
        int x = MARGIN + (leftAreaWidth - BOOK_BUTTON_WIDTH) / 2;
        return new UiRect(x, MARGIN, x + BOOK_BUTTON_WIDTH, MARGIN + BOOK_BUTTON_HEIGHT);
    }

    boolean isDiagramInteractionPoint(double x, double y) {
        return diagram.contains(x, y) && !actionRail.contains(x, y);
    }
}
