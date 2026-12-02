package net.methanium.veiled.client.screen.widgets;

public record UiRect(int left, int top, int right, int bottom) {
    public int width() { return Math.max(0, right - left); }
    public int height() { return Math.max(0, bottom - top); }
    public boolean contains(double x, double y) {
        return x >= left && x < right && y >= top && y < bottom;
    }
}
