package net.methanium.veiled.network.view.cartography;

import net.methanium.veiled.map.model.geometry.CircularPlayArea;
import net.methanium.veiled.map.model.geometry.PlayArea;
import net.methanium.veiled.position.boundary.BoundaryGeometryContract;

public record MapEditorAreaView(PlayArea shape, BoundaryGeometryContract contract) {
    public MapEditorAreaView(PlayArea shape) {
        this(shape, BoundaryGeometryContract.V1);
    }

    public MapEditorAreaView(double centerX, double centerZ, double radius) {
        this(new CircularPlayArea(centerX, centerZ, radius));
    }

    public double centerX() { return shape.centerX(); }
    public double centerZ() { return shape.centerZ(); }
    public double radius() { return shape.radius(); }
}
