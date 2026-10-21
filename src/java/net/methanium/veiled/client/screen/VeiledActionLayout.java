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

    record ActionGrid(UiRect bounds, int columns, int pageSize) {}

    static ActionGrid calculateGrid(UiRect rail, int contextCount) {
        int bottom = Math.max(rail.top(), contextTop(rail, contextCount) - SECTION_GAP - 20);
        int columns = Math.max(1, Math.min(ACTION_COLUMNS, (rail.width() + ACTION_GAP) / (ACTION_SIZE + ACTION_GAP)));
        int rows = (bottom - rail.top() + ACTION_GAP) / (ACTION_SIZE + ACTION_GAP);
        int capacity = rail.width() < ACTION_SIZE ? 0 : rows * columns;
        return new ActionGrid(new UiRect(rail.left(), rail.top(), rail.right(), bottom), columns, capacity);
    }

    static boolean contextFits(UiRect rail, int contextCount) {
        return rail.width() >= CONTEXT_WIDTH && contextTop(rail, contextCount) >= rail.top();
    }

    static UiRect actionSlot(UiRect rail, int columns, int index) {
        int gridWidth = columns * ACTION_SIZE + Math.max(0, columns - 1) * ACTION_GAP;
        int left = rail.left() + (rail.width() - gridWidth) / 2;
        int x = left + index % columns * (ACTION_SIZE + ACTION_GAP);
        int y = rail.top() + index / columns * (ACTION_SIZE + ACTION_GAP);
        return new UiRect(x, y, x + ACTION_SIZE, y + ACTION_SIZE);
    }

    static int contextTop(UiRect rail, int contextCount) {
        return rail.bottom() - contextCount * CONTEXT_HEIGHT - Math.max(0, contextCount - 1) * CONTEXT_GAP;
    }

    static UiRect contextSlot(UiRect rail, int contextCount, int index) {
        int x = rail.left() + (rail.width() - CONTEXT_WIDTH) / 2;
        int y = contextTop(rail, contextCount) + index * (CONTEXT_HEIGHT + CONTEXT_GAP);
        return new UiRect(x, y, x + CONTEXT_WIDTH, y + CONTEXT_HEIGHT);
    }
}
