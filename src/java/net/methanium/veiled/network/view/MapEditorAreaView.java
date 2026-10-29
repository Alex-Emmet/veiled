package net.methanium.veiled.network.view;

public record MapEditorAreaView(net.methanium.veiled.map.PlayArea shape) {
    public MapEditorAreaView(double centerX, double centerZ, double radius) {
        this(new net.methanium.veiled.map.CircularPlayArea(centerX, centerZ, radius));
    }
    public double centerX() { return shape.centerX(); }
    public double centerZ() { return shape.centerZ(); }
    public double radius() { return shape.radius(); }
}
