package net.methanium.veiled.client.screen;

record UiRect(int left, int top, int right, int bottom) {
    int width() { return Math.max(0, right - left); }
    int height() { return Math.max(0, bottom - top); }
    boolean contains(double x, double y) {
        return x >= left && x < right && y >= top && y < bottom;
    }
}

record VeiledScreenLayout(UiRect rolesButton, UiRect knowledgeButton, UiRect rolePicker, DiagramViewport diagram) {
    private static final int MARGIN = 8;
    private static final int HEADER_BOTTOM = 48;
    private static final int ROLE_PICKER_WIDTH = 124;
    private static final int ROLE_PICKER_GAP = 8;

    static VeiledScreenLayout calculate(int width, int height, boolean rolePickerOpen) {
        UiRect roles = new UiRect(8, 8, 78, 28);
        UiRect knowledge = new UiRect(82, 8, 172, 28);
        int pickerLeft = width - MARGIN - ROLE_PICKER_WIDTH;
        int bottom = HotbarLayout.diagramBottom(height);
        UiRect picker = new UiRect(pickerLeft, HEADER_BOTTOM, width - MARGIN, bottom);
        int diagramRight = rolePickerOpen ? pickerLeft - ROLE_PICKER_GAP : width - MARGIN;
        diagramRight = Math.max(MARGIN + 1, diagramRight);
        return new VeiledScreenLayout(roles, knowledge, picker,
            new DiagramViewport(MARGIN, HEADER_BOTTOM, diagramRight, bottom));
    }
}
