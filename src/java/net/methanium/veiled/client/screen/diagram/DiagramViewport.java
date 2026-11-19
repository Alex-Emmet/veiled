package net.methanium.veiled.client.screen.diagram;

public record DiagramViewport(int left, int top, int right, int bottom) {
    public boolean contains(double x, double y) { return x >= left && x < right && y >= top && y < bottom; }
}
