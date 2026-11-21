package net.methanium.veiled.position.boundary;

import java.util.List;

// The contour and collision primitives share the same local origin.
public final class CompiledBoundaryVolume {
    private final BoundaryVolume source;
    private final BoundaryGeometryContract contract;
    private final BoundaryShape shape;

    CompiledBoundaryVolume(BoundaryVolume source, BoundaryGeometryContract contract, BoundaryShape shape) {
        this.source = source;
        this.contract = contract;
        this.shape = shape;
    }

    public BoundaryVolume source() { return source; }
    public BoundaryGeometryContract contract() { return contract; }
    public BoundaryVector origin() { return shape.origin(); }
    public List<BoundaryVector> contour() { return shape.contour(); }
    public List<BoundaryPlane> planes() { return shape.planes(); }
    public List<BoundaryBox> forbidden() { return shape.forbidden(); }

    public boolean contains(BoundaryBox worldBody) {
        var body = worldBody.relativeTo(origin());
        return planes().stream().allMatch(plane -> body.support(plane.normal()) - plane.offset() <= contract.contactSkin())
            && forbidden().stream().noneMatch(body::overlaps);
    }
}
