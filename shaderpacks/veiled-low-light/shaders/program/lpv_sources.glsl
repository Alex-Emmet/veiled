#ifdef VEILED_SECONDARY_LIGHT_ACTIVE
#define LPV_SOURCE_WRITE
#define DIRECT_STATUS_WRITE
#define DIRECT_SOURCE_VALIDATION
#include "/lib/lpv/direct_status.glsl"
#include "/lib/lpv/light_sources.glsl"

layout(local_size_x = 4, local_size_y = 4, local_size_z = 4) in;

void main() {
    if (!opticalBaselineDescriptorMatches() || (readDirectStatus(directReuse) & directReuseSources) != 0u) return;
    ivec3 cell = ivec3(gl_GlobalInvocationID);
    uint flags = 0u;
    if (!opticalCellKnown(cell)) {
        flags = directMissingBaseline;
    } else {
        uint data = opticalMaterialData(cell);
        uint material = opticalMaterialFromData(data);
        if (materialShape(material) == OPTICAL_CROSS_PLANE) flagDirectCutoutDependency();
        if ((data >> VEILED_SCENE_EMISSION_SHIFT) != 0u || materialEmissionLevel(material) != 0u) {
            if (materialSupportsDirect(material) || materialShape(material) == OPTICAL_FLOOR_TORCH) {
                registerLpvLightSource(cell);
            } else {
                flags = directUnsupportedEmitter;
            }
        }
    }

    if (flags != 0u) {
        flagLpvLightBin(lpvLightBin(cell), flags);
        flagDirectSourceStatus(flags);
    }
}
#endif
