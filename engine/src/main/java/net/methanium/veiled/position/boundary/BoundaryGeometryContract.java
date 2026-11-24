package net.methanium.veiled.position.boundary;

public record BoundaryGeometryContract(
    int compilerVersion,
    double maxCircleInwardError,
    int maxCircleSides,
    int maxPolygonOutsideCells,
    double contactSkin,
    int maxContactIterations
) {
    public static final BoundaryGeometryContract V1 = new BoundaryGeometryContract(
        BoundaryLimits.COMPILER_VERSION, BoundaryLimits.MAX_CIRCLE_INWARD_ERROR,
        BoundaryLimits.MAX_CIRCLE_SIDES, BoundaryLimits.MAX_POLYGON_OUTSIDE_CELLS,
        BoundaryLimits.CONTACT_SKIN, BoundaryLimits.MAX_CONTACT_ITERATIONS
    );

    static final int INDEXED_GEOMETRY_VERSION = 2;
    public static final BoundaryGeometryContract V2 = new BoundaryGeometryContract(
        INDEXED_GEOMETRY_VERSION, V1.maxCircleInwardError(), V1.maxCircleSides(), V1.maxPolygonOutsideCells(),
        V1.contactSkin(), V1.maxContactIterations()
    );

    public BoundaryGeometryContract {
        if ((compilerVersion != BoundaryLimits.COMPILER_VERSION && compilerVersion != INDEXED_GEOMETRY_VERSION)
                || !(maxCircleInwardError > 0 && maxCircleInwardError <= BoundaryLimits.MAX_CIRCLE_INWARD_ERROR)
                || maxCircleSides < 3 || maxCircleSides > BoundaryLimits.MAX_CIRCLE_SIDES
                || maxPolygonOutsideCells < 1 || maxPolygonOutsideCells > BoundaryLimits.MAX_POLYGON_OUTSIDE_CELLS
                || !(contactSkin > 0 && contactSkin <= BoundaryLimits.CONTACT_SKIN)
                || maxContactIterations < 1 || maxContactIterations > BoundaryLimits.MAX_CONTACT_ITERATIONS) {
            throw new IllegalArgumentException("Invalid boundary geometry contract");
        }
    }
}
