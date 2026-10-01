package net.methanium.veiled.network.view;

public record MapEditorRegionView(double x, double y, double z, double radius, float yaw, float pitch, double verticalTolerance) {
    public MapEditorRegionView(double x, double y, double z, double radius) {
        this(x, y, z, radius, 0, 0, 2.0);
    }
    public MapEditorRegionView(double x, double y, double z, double radius, float yaw, float pitch) {
        this(x, y, z, radius, yaw, pitch, 2.0);
    }
}
