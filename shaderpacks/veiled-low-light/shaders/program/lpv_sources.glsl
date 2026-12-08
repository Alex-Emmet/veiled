#ifdef VEILED_BLOCK_SHADOWS_ACTIVE
#define LPV_SOURCE_WRITE
#define DIRECT_STATUS_WRITE
#include "/lib/lpv/direct_status.glsl"
#include "/lib/lpv/light_sources.glsl"
#include "/lib/lpv/emitter_bounds.glsl"

layout(local_size_x = 4, local_size_y = 4, local_size_z = 4) in;

bool lpvLightSourceCellKnown(ivec3 cell) {
#ifdef VEILED_WIDE_LOCAL_LIGHTS_ACTIVE
    return wideOpticalCellKnown(cell);
#else
    return opticalCellKnown(cell);
#endif
}

void main() {
    if (!opticalBaselineDescriptorMatches()) return;

    ivec3 cell = ivec3(gl_GlobalInvocationID) + lpvLightSourceFirstCell;
    if (!lpvLightSourceDomainInside(cell)) return;
    ivec3 bin = lpvLightBin(cell);
    if (lpvLightSourceWord(ivec2(lpvLightSourceDirty, lpvLightBinRow(bin))) == 0u) return;

    bool outer = !lpvInside(cell);
    uint flags = 0u;
    bool boundedUncertainty = false;
    if (!lpvLightSourceCellKnown(cell)) {
        flags = directMissingBaseline;
    } else {
        uint data = opticalMaterialData(cell);
        uint material = opticalMaterialFromData(data);
        if (materialShape(material) == OPTICAL_CROSS_PLANE) flagLpvLightBinCutout(bin, outer);
        if ((data >> VEILED_SCENE_EMISSION_SHIFT) != 0u || materialEmissionLevel(material) != 0u) {
            // Analytic lantern proxies stay indexed; each consumer applies its own substitution policy.
            if (materialEmitterKind(material) == OPTICAL_EMITTER_QUADRATURE) {
                if (materialEmitterGeometry(material) == OPTICAL_EMITTER_GEOMETRY_BAKED_BOUNDS) {
                    vec3 lower, upper;
                    flags = bakedEmitterSupport(cell, lower, upper);
                    boundedUncertainty = flags == 0u && !bakedEmitterHasVolume(lower, upper);
                    if (boundedUncertainty) flags = directUnsupportedEmitter;
                }
                if (flags == 0u) {
                    registerLpvLightSource(cell, false);
                }
            } else {
                flags = directUnsupportedEmitter;
            }
        }
    }

    if (boundedUncertainty) {
        registerLpvLightSource(cell, true);
    } else if (flags != 0u) {
        flagLpvLightBin(bin, flags, outer);
    }
}
#endif
