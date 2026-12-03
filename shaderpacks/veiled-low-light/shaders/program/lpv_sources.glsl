#ifdef VEILED_SECONDARY_LIGHT_ACTIVE
#define LPV_SOURCE_WRITE
#define DIRECT_STATUS_WRITE
#define DIRECT_SOURCE_VALIDATION
#include "/lib/lpv/direct_status.glsl"
#include "/lib/lpv/light_sources.glsl"
#include "/lib/lpv/lantern_sources.glsl"
#include "/lib/lpv/emitter_bounds.glsl"

layout(local_size_x = 4, local_size_y = 4, local_size_z = 4) in;

void main() {
    if (!opticalBaselineDescriptorMatches() || (readDirectStatus(directReuse) & directReuseSources) != 0u) return;
    ivec3 cell = ivec3(gl_GlobalInvocationID);
    int lanternCount = veiledLanternCount();
    if (all(equal(cell, ivec3(0)))) {
        if (lanternCount < 0) flagDirectSourceStatus(directGenerationMismatch);
        for (int index = 0; index < lanternCount; ++index) {
            if (veiledLanternAdmitted(veiledLanternGroup(index), lanternCount)) countDirectPossibleEmitter();
        }
    }

    uint flags = 0u;
    bool boundedUncertainty = false;
    if (!opticalCellKnown(cell)) {
        flags = directMissingBaseline;
    } else {
        uint data = opticalMaterialData(cell);
        uint material = opticalMaterialFromData(data);
        if (materialShape(material) == OPTICAL_CROSS_PLANE) flagDirectCutoutDependency();
        if ((data >> VEILED_SCENE_EMISSION_SHIFT) != 0u || materialEmissionLevel(material) != 0u) {
            if (materialEmitterKind(material) == OPTICAL_EMITTER_QUADRATURE) {
                if (!veiledLanternReplacesProxy(cell, lanternCount)) {
                    if (materialEmitterGeometry(material) == OPTICAL_EMITTER_GEOMETRY_BAKED_BOUNDS) {
                        vec3 lower, upper;
                        flags = bakedEmitterSupport(cell, lower, upper);
                        boundedUncertainty = flags == 0u && !bakedEmitterHasVolume(lower, upper);
                        if (boundedUncertainty) flags = directUnsupportedEmitter;
                    }
                    if (flags == 0u) {
                        registerLpvLightSource(cell, false);
                        countDirectPossibleEmitter();
                    }
                }
            } else {
                flags = directUnsupportedEmitter;
            }
        }
    }

    if (boundedUncertainty) {
        registerLpvLightSource(cell, true);
        countDirectPossibleEmitter();
    } else if (flags != 0u) {
        flagLpvLightBin(lpvLightBin(cell), flags);
        flagDirectSourceStatus(flags);
    }
}
#endif
