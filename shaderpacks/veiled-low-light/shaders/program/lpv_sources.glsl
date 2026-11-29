#ifdef VEILED_SECONDARY_LIGHT_ACTIVE
#define LPV_SOURCE_WRITE
#define DIRECT_STATUS_WRITE
#define DIRECT_SOURCE_VALIDATION
#include "/lib/lpv/direct_status.glsl"
#include "/lib/lpv/current_material.glsl"
#include "/lib/lpv/light_sources.glsl"
#include "/lib/lpv/cutout_shadow.glsl"

layout(local_size_x = 4, local_size_y = 4, local_size_z = 4) in;

void main() {
    if (!opticalBaselineDescriptorMatches()) return;
    ivec3 cell = ivec3(gl_GlobalInvocationID);
    if (!opticalCellKnown(cell)) {
        flagDirectSourceStatus(directMissingBaseline);
        return;
    }

    uint material = sampledMaterial(cell);
    uint baseline = texelFetch(veiledOpticalBaselineTex, cell, 0).r;
    if (materialDescriptorIndex(material) != materialDescriptorIndex(baseline)
            || materialFaces(material) != materialFaces(baseline)
            || !materialSupportsDirect(material) ||
            (materialShape(material) == OPTICAL_CROSS_PLANE && !blockCutoutRecordUsable(cell))) {
        flagDirectSourceStatus(directUnsupportedTopology);
        return;
    }
    if (materialEmissionLevel(material) != 0u) registerLpvLightSource(cell);
}
#endif
