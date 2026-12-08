#ifndef VEILED_WATER_LIGHTING_GLSL
#define VEILED_WATER_LIGHTING_GLSL

#include "/lib/atmosphere.glsl"
#include "/lib/localLight.glsl"

// Low-cost medium lighting from normalized levels at a player-relative point; not the surface BRDF.
vec3 veiledWaterIncident(vec3 playerPoint, vec2 levels) {
    levels = clamp(levels, vec2(0.0), vec2(1.0));
    vec3 viewPoint = transpose(mat3(gbufferModelViewInverse)) * (playerPoint - gbufferModelViewInverse[3].xyz);
    return skyIrradiance() * levels.y * levels.y + vanillaBlockIrradiance(levels.x) + heldIrradiance(viewPoint);
}

#endif
