package net.methanium.veiled.client.screen;

final class VeiledActionLayout {
    static final int ACTION_SIZE = 18;
    static final int ACTION_GAP = 3;
    static final int ACTION_COLUMNS = 3;
    static final int CONTEXT_WIDTH = 72;
    static final int CONTEXT_HEIGHT = 20;
    static final int CONTEXT_GAP = 4;
    static final int SECTION_GAP = 6;

    private VeiledActionLayout() {}

    static UiRect actionSlot(UiRect rail, int actionCount, int index) {
        int columns = Math.max(1, Math.min(ACTION_COLUMNS, actionCount));
        int gridWidth = columns * ACTION_SIZE + Math.max(0, columns - 1) * ACTION_GAP;
        int left = rail.left() + (rail.width() - gridWidth) / 2;
        int x = left + index % columns * (ACTION_SIZE + ACTION_GAP);
        int y = rail.top() + index / columns * (ACTION_SIZE + ACTION_GAP);
        return new UiRect(x, y, x + ACTION_SIZE, y + ACTION_SIZE);
    }

    static int contextTop(UiRect rail, int actionCount) {
        if (actionCount == 0) return rail.top();
        int columns = Math.min(ACTION_COLUMNS, actionCount);
        int rows = (actionCount + columns - 1) / columns;
        return rail.top() + rows * (ACTION_SIZE + ACTION_GAP) + SECTION_GAP;
    }

    static UiRect contextSlot(UiRect rail, int actionCount, int index) {
        int x = rail.left() + (rail.width() - CONTEXT_WIDTH) / 2;
        int y = contextTop(rail, actionCount) + index * (CONTEXT_HEIGHT + CONTEXT_GAP);
        return new UiRect(x, y, x + CONTEXT_WIDTH, y + CONTEXT_HEIGHT);
    }
}
