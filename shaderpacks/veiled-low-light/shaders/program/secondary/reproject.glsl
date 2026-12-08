#ifdef VEILED_SECONDARY_LIGHT_ACTIVE
#define DIRECT_STATUS_WRITE
#include "/lib/lpv/direct_status.glsl"
#include "/lib/lpv/secondary_domain.glsl"
#include "/lib/lpv/interval.glsl"

layout(local_size_x = 4, local_size_y = 4, local_size_z = 4) in;
uniform sampler3D veiledSecondaryATex;
layout(rgba32f) uniform writeonly image3D veiledSecondaryB;

void main() {
    uint reuse = readDirectStatus(directReuse);
    if ((reuse & directReuseSecondary) != 0u) return;
    ivec3 cell = ivec3(gl_GlobalInvocationID);
    ivec3 oldCell = cell + cameraPositionInt - directPublicationOrigin();
    vec4 history = vec4(0.0);
    if (secondaryCellInSolveDomain(cell) && currentSecondarySeedsMatch()) {
        bool compatible = previousDirectPublicationMatches()
            && secondaryCellInSolveDomain(oldCell, previousSecondaryDomainBounds());
        bool exactHistory = compatible && readDirectStatus(directIterateReusable) != 0u;
        if (secondaryUsesIntervals()) {
            bool intervalHistory = compatible && readDirectStatus(directIntervalPublished) != 0u;
            history = exactHistory || intervalHistory ? texelFetch(veiledSecondaryATex, oldCell, 0)
                : packSecondaryInterval(RadianceInterval(vec3(0.0), vec3(secondaryFieldBound())));
        } else if (exactHistory && opticalCellKnown(cell)) {
            history = texelFetch(veiledSecondaryATex, oldCell, 0);
        }
    }
    imageStore(veiledSecondaryB, cell, history);
}
#endif
