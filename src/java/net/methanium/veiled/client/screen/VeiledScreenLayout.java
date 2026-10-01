package net.methanium.veiled.client.screen;

record VeiledScreenLayout(UiRect bookAndLettersButton, UiRect rolePicker, DiagramViewport diagram) {
    private static final int MARGIN = 8;
    private static final int HEADER_BOTTOM = 48;
    private static final int ROLE_PICKER_WIDTH = 124;
    private static final int ROLE_PICKER_GAP = 8;

    static VeiledScreenLayout calculate(int width, int height, boolean rolePickerOpen) {
        UiRect bookAndLetters = new UiRect(MARGIN, MARGIN, MARGIN + 48, MARGIN + 32);
        int pickerLeft = width - MARGIN - ROLE_PICKER_WIDTH;
        int bottom = HotbarLayout.diagramBottom(height);
        UiRect picker = new UiRect(pickerLeft, HEADER_BOTTOM, width - MARGIN, bottom);
        int diagramRight = rolePickerOpen ? pickerLeft - ROLE_PICKER_GAP : width - MARGIN;
        diagramRight = Math.max(MARGIN + 1, diagramRight);
        return new VeiledScreenLayout(bookAndLetters, picker,
            new DiagramViewport(MARGIN, HEADER_BOTTOM, diagramRight, bottom));
    }
}
