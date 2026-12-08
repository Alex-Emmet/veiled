#ifndef VEILED_SCENE_MEDIUM_GLSL
#define VEILED_SCENE_MEDIUM_GLSL

#include "/lib/atmosphere.glsl"
#include "/lib/atmosphere/segment.glsl"
#include "/lib/localLight.glsl"

void veiledAddSceneMedium(inout FogResult result, float pathLength, float extinction, vec3 sourceRadiance) {
    if (pathLength <= 0.0 || extinction <= 0.0) return;
    result = composeFog(result, integrateMediumSegment(MediumSegment(extinction * pathLength, sourceRadiance, 0.0)));
}

// The caller certifies cell coverage. This ambient policy evaluates at most two segments per cell.
bool veiledIntegrateKnownCellMedium(inout FogResult result, vec3 origin, vec3 direction, ivec3 cell,
        float start, float end, uint waterHeight, vec2 light, float worldHeight, float airExtinction, vec3 sky) {
    vec3 interval = vec3(start, end, direction.y);
    vec3 medium = vec3(origin.y, worldHeight, airExtinction);
    if (any(isnan(interval)) || any(isinf(interval)) || any(isnan(medium)) || any(isinf(medium))
            || end < start || waterHeight > 9u) return false;
    if (end == start) return true;

    vec3 airSource = sky * light.y * light.y + 0.035 * blockLightColor * light.x * light.x;
    float waterExtinction = 0.065 * (UNDERWATER_FOG_STRENGTH / 100.0);
    vec3 waterSource = vec3(0.05, 0.17, 0.25) *
        (sky * light.y * light.y + vanillaBlockIrradiance(light.x));
    FogResult evaluated = result;
    if (waterHeight == 0u) {
        veiledAddSceneMedium(evaluated, fogPathLength(end - start, worldHeight + direction.y * start, direction.y),
            airExtinction, airSource);
    } else if (waterHeight == 9u) {
        veiledAddSceneMedium(evaluated, end - start, waterExtinction, waterSource);
    } else {
        float surface = float(cell.y) + float(waterHeight) / 9.0;
        bool startsInWater = origin.y + direction.y * start < surface;
        bool endsInWater = origin.y + direction.y * end < surface;
        float split = startsInWater == endsInWater ? end : clamp((surface - origin.y) / direction.y, start, end);

        if (startsInWater) {
            veiledAddSceneMedium(evaluated, split - start, waterExtinction, waterSource);
            veiledAddSceneMedium(evaluated, fogPathLength(end - split, worldHeight + direction.y * split, direction.y),
                airExtinction, airSource);
        } else {
            veiledAddSceneMedium(evaluated, fogPathLength(split - start, worldHeight + direction.y * start, direction.y),
                airExtinction, airSource);
            veiledAddSceneMedium(evaluated, end - split, waterExtinction, waterSource);
        }
    }
    vec4 transfer = vec4(evaluated.radiance, evaluated.transmittance);
    if (any(isnan(transfer)) || any(isinf(transfer))) return false;

    result = evaluated;
    return true;
}

#endif
