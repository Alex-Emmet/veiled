#ifdef VEILED_SECONDARY_LIGHT_ACTIVE
#define DIRECT_STATUS_WRITE
#include "/lib/lpv/direct_status.glsl"
#include "/lib/lpv/secondary_domain.glsl"

layout(local_size_x = 4, local_size_y = 4, local_size_z = 4) in;
uniform sampler3D veiledSecondaryATex;
layout(rgba32f) uniform writeonly image3D veiledSecondaryB;

void main() {
    if ((readDirectStatus(directReuse) & directReuseSecondary) != 0u) return;
    ivec3 cell = ivec3(gl_GlobalInvocationID);
    ivec3 oldCell = cell + cameraPositionInt - directPublicationOrigin();
    vec4 history = vec4(0.0);
    if (opticalBaselineDescriptorMatches() && directPublicationMatches(frameCounter - 1)
            && readDirectStatus(directIterateReusable) != 0u && secondaryCellInSolveDomain(cell)
            && opticalCellKnown(cell) && lpvInside(oldCell)) {
        // The current seed and stencil validate this starting point before display.
        history = texelFetch(veiledSecondaryATex, oldCell, 0);
    }
    imageStore(veiledSecondaryB, cell, history);
}
#endif
