package net.methanium.veiled.position.boundary;

public final class BoundaryLimits {
    private BoundaryLimits() {}
    public static final int MAX_VOLUMES = 8;
    public static final int MAX_VOLUME_ID_CHARS = 80;
    public static final int MAX_PAYLOAD_BYTES = 16 * 1024;
    public static final int MAX_POLYGON_VERTICES = 64;

    // Proposed fixed simulation contract for the new capability.
    public static final int COMPILER_VERSION = 1;
    public static final double MAX_CIRCLE_INWARD_ERROR = 1.0 / 1024.0;
    public static final int MAX_CIRCLE_SIDES = 2048;
    public static final int MAX_POLYGON_OUTSIDE_CELLS = 4096;
    public static final int MAX_PLAN_PLANES = 4096;
    public static final double CONTACT_SKIN = 1.0e-7;
    public static final int MAX_CONTACT_ITERATIONS = 16;
}
