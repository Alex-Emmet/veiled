package net.methanium.veiled.position.boundary;

import java.util.List;

interface BoundaryPrimitive {
    BoundaryVector origin();
    List<BoundaryVector> contour();
    long estimatedBytes();
    boolean contains(BoundaryBox local, double skin);
    boolean hasPlacementClearance(BoundaryBox local, double skin);
    HorizontalBoundaryMath.Hit firstHit(BoundaryBox local, BoundaryVector delta, double skin);
}
