#ifndef VEILED_SCENE_MEDIUM_GLSL
#define VEILED_SCENE_MEDIUM_GLSL

#include "/lib/atmosphere.glsl"
#include "/lib/localLight.glsl"

void veiledAddSceneMedium(inout FogResult result, float pathLength, float extinction, vec3 source) {
    if (pathLength <= 0.0 || extinction <= 0.0) return;
    float transmission = exp(-extinction * pathLength);
    result.radiance += result.transmittance * (1.0 - transmission) * source;
    result.transmittance *= transmission;
}

void veiledSceneMedium(inout FogResult result, vec3 origin, vec3 direction, ivec3 cell,
        float start, float end, uint waterHeight, vec2 light, float worldHeight, float airExtinction, vec3 sky) {
    if (end <= start) return;

    vec3 airSource = sky * light.y * light.y + 0.035 * blockLightColor * light.x * light.x;
    float waterExtinction = 0.065 * (UNDERWATER_FOG_STRENGTH / 100.0);
    vec3 waterSource = vec3(0.05, 0.17, 0.25) *
        (sky * light.y * light.y + vanillaBlockIrradiance(light.x));
    if (waterHeight == 0u) {
        veiledAddSceneMedium(result, fogPathLength(end - start, worldHeight + direction.y * start, direction.y),
            airExtinction, airSource);
    } else if (waterHeight == 9u) {
        veiledAddSceneMedium(result, end - start, waterExtinction, waterSource);
    } else {
        float surface = float(cell.y) + float(waterHeight) / 9.0;
        bool startsInWater = origin.y + direction.y * start < surface;
        bool endsInWater = origin.y + direction.y * end < surface;
        float split = startsInWater == endsInWater ? end : clamp((surface - origin.y) / direction.y, start, end);

        if (startsInWater) {
            veiledAddSceneMedium(result, split - start, waterExtinction, waterSource);
            veiledAddSceneMedium(result, fogPathLength(end - split, worldHeight + direction.y * split, direction.y),
                airExtinction, airSource);
        } else {
            veiledAddSceneMedium(result, fogPathLength(split - start, worldHeight + direction.y * start, direction.y),
                airExtinction, airSource);
            veiledAddSceneMedium(result, end - split, waterExtinction, waterSource);
        }
    }
}

#endif
