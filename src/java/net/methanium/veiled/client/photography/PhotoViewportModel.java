package net.methanium.veiled.client.photography;

public final class PhotoViewportModel {
    private final int imageWidth;
    private final int imageHeight;
    private double zoom = 1;
    private double panX;
    private double panY;
    private int left, top, width, height;

    public PhotoViewportModel(int imageWidth, int imageHeight) {
        if (imageWidth <= 0 || imageHeight <= 0) throw new IllegalArgumentException("Invalid image size");
        this.imageWidth = imageWidth;
        this.imageHeight = imageHeight;
    }

    public void viewport(int left, int top, int width, int height) {
        double oldScale = scale();
        this.left = left; this.top = top;
        this.width = Math.max(0, width); this.height = Math.max(0, height);
        double newScale = scale();
        if (oldScale > 0 && newScale > 0) {
            panX *= newScale / oldScale;
            panY *= newScale / oldScale;
        }
        clamp();
    }

    public boolean contains(double x, double y) {
        return x >= left && y >= top && x < left + width && y < top + height;
    }

    public void fit() { zoom = 1; panX = 0; panY = 0; }
    public void resetPosition() { panX = 0; panY = 0; }
    public void zoom(double factor, double x, double y) {
        if (!Double.isFinite(factor) || factor <= 0 || !Double.isFinite(x) || !Double.isFinite(y)) return;
        double oldScale = scale();
        if (oldScale <= 0) return;
        double offsetX = x - (left + width / 2.0);
        double offsetY = y - (top + height / 2.0);
        zoom = Math.clamp(zoom * factor, 1, 5);
        double ratio = scale() / oldScale;
        panX = offsetX - (offsetX - panX) * ratio;
        panY = offsetY - (offsetY - panY) * ratio;
        clamp();
    }
    public void zoomAtCenter(double factor) { zoom(factor, left + width / 2.0, top + height / 2.0); }
    public void pan(double dx, double dy) {
        if (!Double.isFinite(dx) || !Double.isFinite(dy)) return;
        panX += dx; panY += dy; clamp();
    }
    public double scale() {
        if (width <= 0 || height <= 0) return 0;
        return Math.min(1, Math.min(width / (double) imageWidth, height / (double) imageHeight)) * zoom;
    }
    public int drawWidth() { return (int) Math.round(imageWidth * scale()); }
    public int drawHeight() { return (int) Math.round(imageHeight * scale()); }
    public int x() { return (int) Math.round(left + width / 2.0 - drawWidth() / 2.0 + panX); }
    public int y() { return (int) Math.round(top + height / 2.0 - drawHeight() / 2.0 + panY); }
    private void clamp() {
        double overflowX = Math.max(0, imageWidth * scale() - width) / 2;
        double overflowY = Math.max(0, imageHeight * scale() - height) / 2;
        panX = Math.clamp(panX, -overflowX, overflowX);
        panY = Math.clamp(panY, -overflowY, overflowY);
    }
}
