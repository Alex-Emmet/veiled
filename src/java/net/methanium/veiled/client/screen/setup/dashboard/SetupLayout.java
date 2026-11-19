package net.methanium.veiled.client.screen.setup.dashboard;

import net.methanium.veiled.client.screen.*;

public final class SetupLayout {
    private SetupLayout() {}
    public static int contentWidth(int width) { return Math.max(1, Math.min(340, width - 24)); }
    public static int left(int width) { return (width - contentWidth(width)) / 2; }
    public static int right(int width) { return left(width) + contentWidth(width); }
    public static int footerY(int height) { return height - 30; }
    public static int viewportBottom(int height) { return height - 42; }
}
