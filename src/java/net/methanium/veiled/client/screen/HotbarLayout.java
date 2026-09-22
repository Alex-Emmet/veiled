package net.methanium.veiled.client.screen;

final class HotbarLayout {
    static final int WIDTH = 182;
    static final int HEIGHT = 22;
    static final int SLOT_SIZE = 20;
    static final int ITEM_SIZE = 16;
    static final int SLOT_COUNT = 9;

    private HotbarLayout() {}

    static int x(int screenWidth) {
        return screenWidth / 2 - WIDTH / 2;
    }

    static int y(int screenHeight) {
        return screenHeight - HEIGHT;
    }

    static int itemX(int screenWidth, int slot) {
        return x(screenWidth) + 3 + slot * SLOT_SIZE;
    }

    static int itemY(int screenHeight) {
        return y(screenHeight) + 3;
    }
}
