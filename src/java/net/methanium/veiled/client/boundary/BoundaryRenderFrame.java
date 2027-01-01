package net.methanium.veiled.client.boundary;

import java.util.List;
import net.methanium.veiled.client.photography.CapturePurpose;
import net.methanium.veiled.config.model.BoundaryPresentationSettings;
import net.methanium.veiled.spatial.SpatialContextId;

// One extracted view. Scalars and an immutable mesh only, so delayed drawing never reads live client state.
public record BoundaryRenderFrame(
    SpatialContextId contextId,
    long connectionEpoch,
    long boundaryRevision,
    BoundaryMeshCache.Mesh mesh,
    float offsetX, float offsetY, float offsetZ,
    float bodyMinX, float bodyMinY, float bodyMinZ,
    float bodyMaxX, float bodyMaxY, float bodyMaxZ,
    int viewportWidth, int viewportHeight,
    boolean firstPerson,
    boolean fadeFromFeet,
    // Too far away to show anything but crossings.
    boolean distant,
    List<BoundaryCrossings.Crossing> crossings,
    CapturePurpose purpose,
    BoundaryPresentationSettings presentation,
    float animationSeconds
) {
    public boolean drawBoundary() { return !purpose.omitsGuidance() && !(distant && crossings.isEmpty()); }

    BoundaryRenderFrame withCrossings(List<BoundaryCrossings.Crossing> crossings) {
        return new BoundaryRenderFrame(contextId, connectionEpoch, boundaryRevision, mesh, offsetX, offsetY, offsetZ,
            bodyMinX, bodyMinY, bodyMinZ, bodyMaxX, bodyMaxY, bodyMaxZ, viewportWidth, viewportHeight, firstPerson,
            fadeFromFeet, distant, crossings, purpose, presentation, animationSeconds);
    }
}
