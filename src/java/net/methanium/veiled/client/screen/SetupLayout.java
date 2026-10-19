package net.methanium.veiled.client.screen;

final class SetupLayout {
    private SetupLayout() {}
    static int contentWidth(int width) { return Math.max(1, Math.min(340, width - 24)); }
    static int left(int width) { return (width - contentWidth(width)) / 2; }
    static int right(int width) { return left(width) + contentWidth(width); }
    static int footerY(int height) { return height - 30; }
    static int viewportBottom(int height) { return height - 42; }
}
