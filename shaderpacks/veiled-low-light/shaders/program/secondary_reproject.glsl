#ifdef VEILED_SECONDARY_LIGHT_ACTIVE
#include "/lib/lpv/direct_status.glsl"
#include "/lib/lpv/current_material.glsl"
#include "/lib/lpv/secondary_domain.glsl"

layout(local_size_x = 4, local_size_y = 4, local_size_z = 4) in;
uniform sampler3D veiledSecondaryATex;
layout(rgba16f) uniform writeonly image3D veiledSecondaryB;

void main() {
    ivec3 cell = ivec3(gl_GlobalInvocationID);
    ivec3 oldCell = cell + cameraPositionInt - directPublicationOrigin();
    vec4 history = vec4(0.0);
    if (opticalBaselineDescriptorMatches() && directPublicationMatches(frameCounter - 1)
            && readDirectStatus(directStreak) > 0u && secondaryCellInSolveDomain(cell)
            && opticalCellKnown(cell) && lpvInside(oldCell)) {
        uint previous = lpvWriteA() ? texelFetch(veiledMaterialBTex, oldCell, 0).r
            : texelFetch(veiledMaterialATex, oldCell, 0).r;
        if (previous == sampledMaterial(cell)) history = texelFetch(veiledSecondaryATex, oldCell, 0);
    }
    imageStore(veiledSecondaryB, cell, history);
}
#endif
