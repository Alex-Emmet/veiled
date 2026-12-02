package net.methanium.veiled.client.recap;

public final class RecapTooltipViewport {
    public record Rect(int x, int y, int width, int height) {
        public Rect { if (width < 0 || height < 0) throw new IllegalArgumentException("Negative extent"); }
        public boolean contains(double px, double py) { return px >= x && py >= y && px < (long) x + width && py < (long) y + height; }
    }
    private RecapTooltipViewport() {}
    public static Rect fit(int viewportWidth, int viewportHeight, int desiredWidth, long desiredHeight, int x, int y) {
        if (viewportWidth < 0 || viewportHeight < 0 || desiredWidth < 0 || desiredHeight < 0) throw new IllegalArgumentException("Negative geometry");
        int width = Math.min(viewportWidth, desiredWidth), height = (int) Math.min(viewportHeight, desiredHeight);
        return new Rect(Math.max(0, Math.min(x, viewportWidth - width)), Math.max(0, Math.min(y, viewportHeight - height)), width, height);
    }
    public static long clampScroll(long requested, long contentHeight, int visibleHeight) {
        if (contentHeight < 0 || visibleHeight < 0) throw new IllegalArgumentException("Negative geometry");
        return Math.max(0L, Math.min(requested, Math.max(0L, contentHeight - visibleHeight)));
    }
}
