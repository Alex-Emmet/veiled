#ifndef VEILED_WATER_PRIMARY_GLSL
#define VEILED_WATER_PRIMARY_GLSL

#include "/lib/optics/water_medium.glsl"
#include "/lib/optics/water_lighting.glsl"
#include "/lib/pipeline/coordinates.glsl"
#ifdef VEILED_BLOCK_SHADOWS_ACTIVE
#include "/lib/lpv/direct_status.glsl"
#include "/lib/scene/light_levels.glsl"
#endif

struct VeiledPrimaryWater {
    FogResult transfer;
    bool spatialLightingKnown;
};

// One homogeneous segment lit at its midpoint; the known flag covers only that light-level sample.
VeiledPrimaryWater veiledPrimaryWater(vec3 pointView) {
    vec3 midpoint = 0.5 * (playerPointFromView(vec3(0.0)) + playerPointFromView(pointView));
    vec2 levels = clamp(vec2(eyeBrightnessSmooth) / 240.0, vec2(0.0), vec2(1.0));
    bool known = false;
#ifdef VEILED_BLOCK_SHADOWS_ACTIVE
    ivec3 cell = ivec3(floor(lpvPosition(midpoint)));
    if (opticalBaselineDescriptorMatches() && opticalCellKnown(cell)) {
        levels = veiledSceneLightLevels(opticalSceneCell(cell));
        known = true;
    }
#endif
    return VeiledPrimaryWater(veiledWaterSegment(length(pointView), veiledWaterIncident(midpoint, levels)), known);
}

#endif
