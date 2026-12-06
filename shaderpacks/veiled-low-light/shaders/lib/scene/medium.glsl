#ifndef VEILED_SCENE_MEDIUM_GLSL
#define VEILED_SCENE_MEDIUM_GLSL

#include "/lib/atmosphere.glsl"
#include "/lib/localLight.glsl"
#include "/lib/pipeline/generated_runtime_parameters.glsl"

void veiledAddSceneMedium(inout FogResult result, float pathLength, float extinction, vec3 source) {
    if (pathLength <= 0.0 || extinction <= 0.0) return;
    float transmission = exp(-extinction * pathLength);
    result = composeFog(result, FogResult((1.0 - transmission) * source, transmission, 0.0));
}

void veiledSceneMedium(inout FogResult result, vec3 direction, float start, float end, uint medium,
        vec2 light, float worldHeight, float airExtinction, vec3 sky) {
    if (end <= start) return;

    if (medium == VEILED_SCENE_MEDIUM_WATER) {
        vec3 waterSource = vec3(0.05, 0.17, 0.25) *
            (sky * light.y * light.y + vanillaBlockIrradiance(light.x));
        veiledAddSceneMedium(result, end - start, waterExtinctionCoefficient(), waterSource);
    } else {
        vec3 airSource = sky * light.y * light.y + 0.035 * blockLightColor * light.x * light.x;
        veiledAddSceneMedium(result, fogPathLength(end - start, worldHeight + direction.y * start, direction.y),
            airExtinction, airSource);
    }
}

#endif
