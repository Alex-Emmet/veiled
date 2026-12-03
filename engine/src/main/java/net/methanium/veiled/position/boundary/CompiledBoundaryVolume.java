package net.methanium.veiled.position.boundary;

import java.util.List;

// The contour and collision primitives share the same local origin.
public final class CompiledBoundaryVolume {
    private final BoundaryVolume source;
    private final BoundaryGeometryContract contract;
    private final BoundaryPrimitive shape;

    CompiledBoundaryVolume(BoundaryVolume source, BoundaryGeometryContract contract, BoundaryPrimitive shape) {
        this.source = source;
        this.contract = contract;
        this.shape = shape;
    }

    public BoundaryVolume source() { return source; }
    public BoundaryGeometryContract contract() { return contract; }
    public BoundaryVector origin() { return shape.origin(); }
    public List<BoundaryVector> contour() { return shape.contour(); }
    public long estimatedBytes() { return shape.estimatedBytes(); }

    BoundaryPrimitive shape() { return shape; }

    public boolean contains(BoundaryBox worldBody) {
        return shape.contains(worldBody.relativeTo(origin()), contract.contactSkin());
    }

    boolean hasPlacementClearance(BoundaryBox worldBody) {
        return shape.hasPlacementClearance(worldBody.relativeTo(origin()), contract.contactSkin());
    }

    HorizontalBoundaryMath.Hit firstHit(BoundaryBox worldBody, BoundaryVector delta) {
        return shape.firstHit(worldBody.relativeTo(origin()), delta, contract.contactSkin());
    }
}
