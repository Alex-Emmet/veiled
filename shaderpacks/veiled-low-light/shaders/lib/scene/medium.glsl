#ifndef VEILED_SCENE_MEDIUM_GLSL
#define VEILED_SCENE_MEDIUM_GLSL

#include "/lib/atmosphere.glsl"
#include "/lib/atmosphere/segment.glsl"
#include "/lib/localLight.glsl"
#include "/lib/pipeline/generated_runtime_parameters.glsl"
#include "/lib/optics/water_medium.glsl"
#include "/lib/optics/water_lighting.glsl"

void veiledAddSceneMedium(inout FogResult result, float pathLength, float extinction, vec3 source) {
    if (pathLength <= 0.0 || extinction <= 0.0) return;
    result = composeFog(result, integrateMediumSegment(MediumSegment(extinction * pathLength, source, 0.0)));
}

void veiledSceneMedium(inout FogResult result, vec3 originPlayer, vec3 direction, float start, float end, uint medium,
        vec2 light, float worldHeight, float airExtinction, vec3 sky) {
    if (end <= start) return;

    if (medium == VEILED_SCENE_MEDIUM_WATER) {
        // Water takes unscaled sky through the shared adapter; sky here is the air-scaled term.
        vec3 midpoint = originPlayer + direction * (0.5 * (start + end));
        result = composeFog(result, veiledWaterSegment(end - start, veiledWaterIncident(midpoint, light)));
    } else {
        vec3 airSource = sky * light.y * light.y + 0.035 * blockLightColor * light.x * light.x;
        veiledAddSceneMedium(result, fogPathLength(end - start, worldHeight + direction.y * start, direction.y),
            airExtinction, airSource);
    }
}

#endif
