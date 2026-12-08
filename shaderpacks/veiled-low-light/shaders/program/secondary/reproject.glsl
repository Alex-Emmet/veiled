#ifdef VEILED_SECONDARY_LIGHT_ACTIVE
#define DIRECT_STATUS_WRITE
#include "/lib/lpv/direct_status.glsl"
#include "/lib/lpv/secondary_domain.glsl"
#include "/lib/lpv/interval.glsl"

layout(local_size_x = 4, local_size_y = 4, local_size_z = 4) in;
uniform sampler3D veiledSecondaryATex;
layout(rgba32f) uniform writeonly image3D veiledSecondaryB;

void main() {
    uint reuse = readSecondaryWork(directReuse);
    if ((reuse & directReuseSecondary) != 0u) return;
    if (readSecondaryWork(secondaryPendingSeeds) != 0u && !secondaryUsesIntervals()) return;
    ivec3 cell = ivec3(gl_GlobalInvocationID);
    ivec3 oldCell = cell + cameraPositionInt - previousSecondaryOrigin();
    vec4 history = vec4(0.0);
    if (secondaryUsesIntervals()) {
        if (secondaryCellInSolveDomain(cell)) {
            ivec4 priorBounds = ivec4((uvec4(previousSecondary(directDomainStamp))
                >> uvec4(0u, 8u, 16u, 24u)) & 255u) - 1;
            bool reuseHistory = previousSecondaryDescriptorValid()
                && previousSecondary(directIntervalPublished) != 0u && secondaryCellInSolveDomain(oldCell, priorBounds);
            history = reuseHistory ? texelFetch(veiledSecondaryATex, oldCell, 0)
                : packSecondaryInterval(RadianceInterval(vec3(0.0), vec3(secondaryFieldBound())));
        }
    } else if (opticalBaselineDescriptorMatches() && previousSecondaryDescriptorValid()
            && previousSecondary(directIterateReusable) != 0u && secondaryCellInSolveDomain(cell)
            && opticalCellKnown(cell) && lpvInside(oldCell)) {
        // The current seed and stencil validate this starting point before display.
        history = texelFetch(veiledSecondaryATex, oldCell, 0);
    }
    imageStore(veiledSecondaryB, cell, history);
}
#endif
