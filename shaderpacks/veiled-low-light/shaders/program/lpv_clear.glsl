#include "/lib/lpv/propagate.glsl"

layout(local_size_x = 4, local_size_y = 4, local_size_z = 4) in;

#ifdef VEILED_BLOCK_SHADOWS_ACTIVE
#define LPV_SOURCE_WRITE
#include "/lib/lpv/light_sources.glsl"
#include "/lib/lpv/direct_status.glsl"

layout(rgba32ui) uniform writeonly uimage3D veiledCutouts;
#endif

void main() {
    ivec3 cell = ivec3(gl_GlobalInvocationID);
    uint baseline = 0u;
#ifdef VEILED_BLOCK_SHADOWS_ACTIVE
    if (opticalBaselineDescriptorMatches() && opticalCellKnown(cell)) {
        baseline = opticalMaterial(cell);
    }
#endif
    if (lpvWriteA()) imageStore(veiledMaterialA, cell, uvec4(baseline));
    else imageStore(veiledMaterialB, cell, uvec4(baseline));

#ifdef VEILED_BLOCK_SHADOWS_ACTIVE
    imageStore(veiledCutouts, cell, uvec4(0u));
    if (all(lessThan(cell, ivec3(lpvLightBinsPerAxis)))
            && !(veiledInteractiveView && publishedDirectSceneMatches(frameCounter - 1))) {
        clearLpvLightBin(cell);
    }
#endif

    if (all(equal(cell, ivec3(0)))) publishLpvState(0, uvec4(0u));
}
