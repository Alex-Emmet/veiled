package net.methanium.veiled.client.screen;

record UiRect(int left, int top, int right, int bottom) {
    int width() { return Math.max(0, right - left); }
    int height() { return Math.max(0, bottom - top); }
    boolean contains(double x, double y) {
        return x >= left && x < right && y >= top && y < bottom;
    }
}
