#ifndef VEILED_SURFACE_LIGHT_GLSL
#define VEILED_SURFACE_LIGHT_GLSL

#include "/lib/localLight.glsl"
#include "/lib/skylight.glsl"
#ifdef VEILED_LPV_ACTIVE
#include "/lib/lpv/sample.glsl"
#endif
#if defined(HAS_SURFACE_NORMAL) && defined(VEILED_SECONDARY_LIGHT_ACTIVE)
#include "/lib/lpv/secondary_sample.glsl"
#endif

uniform float ambientLight;

vec3 veiledSurfaceBlockLight(vec2 lightLevels, vec3 point, vec3 normal, out vec4 volume) {
    vec3 vanilla = vanillaBlockIrradiance(lightLevels.x);
    volume = vec4(0.0);
#ifdef VEILED_LPV_ACTIVE
    vec3 receiver = point + normal * lightReceiverOffset;
    volume = sampleLightVolume(receiver);
    vanilla = colourOnlyBlockLight(vanilla, volume);
#if defined(HAS_SURFACE_NORMAL) && defined(VEILED_SECONDARY_LIGHT_ACTIVE)
    if (dot(normal, normal) > 0.0) vanilla = resolveSecondaryBlockLight(receiver, normal, vanilla);
#endif
#endif
    return vanilla;
}

#ifdef DIRECTIONAL_LIGHTING
vec3 veiledDirectionalSky(vec3 normalView, vec3 sky, float ao, out vec3 activeLightView,
        out vec3 primary, out vec3 secondary) {
    vec3 sun = max(dot(normalView, normalize(sunPosition)), 0.0) * sunIrradiance();
    vec3 moon = max(dot(normalView, normalize(moonPosition)), 0.0) * moonIrradiance();
    float scale = hasSkylight ? 0.60 * mix(1.0, 0.22, rainStrength) : 0.0;
    bool lunar;
    activeLightView = skyLightDirection(lunar);
    primary = scale * (lunar ? moon : sun);
    secondary = scale * (lunar ? sun : moon);
    return 0.68 * sky * ao;
}
#endif

vec3 veiledSurfaceIrradianceOverPi(vec2 lightLevels, float ao, vec3 sky, vec3 block) {
    return sky * (lightLevels.y * lightLevels.y) + ao * (block + vec3(ambientLight));
}

vec3 veiledSurfaceEmission(vec3 albedo, uint glow) {
    if (glow == 0u) return vec3(0.0);
    float strength = glow == 2u ? 2.4 : 3.3 * smoothstep(0.30, 0.72, luminance(albedo));
    return albedo * strength;
}

#endif
