#ifndef VEILED_SURFACE_LIGHT_GLSL
#define VEILED_SURFACE_LIGHT_GLSL

#include "/lib/localLight.glsl"
#include "/lib/pipeline/coordinates.glsl"
#include "/lib/skylight.glsl"
#include "/lib/lighting/celestial_direct.glsl"
#ifdef VEILED_LPV_ACTIVE
#include "/lib/lpv/sample.glsl"
#endif
#if defined(HAS_SURFACE_NORMAL) && defined(VEILED_BLOCK_SHADOWS_ACTIVE)
#include "/lib/lighting/local_query.glsl"
#ifdef VEILED_WIDE_LOCAL_LIGHTS_ACTIVE
#include "/lib/lighting/wide_field.glsl"
#endif
#endif

uniform float ambientLight;

vec3 veiledSurfaceBlockLight(vec2 lightLevels, vec3 point, vec3 normal, out vec4 volume) {
    vec3 vanilla = vanillaBlockIrradiance(lightLevels.x);
    volume = vec4(0.0);
#ifdef VEILED_LPV_ACTIVE
    vec3 receiver = point + normal * lightReceiverOffset;
    volume = sampleLightVolume(receiver);
    vanilla = colourOnlyBlockLight(vanilla, volume);
#endif
    return vanilla;
}

#if defined(HAS_SURFACE_NORMAL) && defined(VEILED_BLOCK_SHADOWS_ACTIVE)
#if VEILED_RENDER_DEBUG == 36
vec3 veiledWideLightingDiagnostic = vec3(0.0);
#endif

vec3 veiledComposeBlockLight(DirectLightEvaluation evaluation, vec2 lightLevels,
        vec3 point, vec3 geometricNormal, vec3 shadingNormal, bool requireVolumeDiagnostic, out vec4 volume) {
    float nearCoverage = evaluation.replacementWeight;
    vec3 nearDiffuse = evaluation.replacementDiffuseOverPi;
    volume = vec4(0.0);
#if VEILED_RENDER_DEBUG == 36
    veiledWideLightingDiagnostic = vec3(nearCoverage, 0.0, 0.0);
#endif
    if (nearCoverage >= 1.0 && !requireVolumeDiagnostic) {
        return nearDiffuse + evaluation.coveredIndirectOverPi;
    }

    vec4 wide = vec4(0.0);
#ifdef VEILED_WIDE_LOCAL_LIGHTS_ACTIVE
    if (nearCoverage < 1.0) wide = sampleWideField(point, geometricNormal, shadingNormal);
#endif
#if VEILED_RENDER_DEBUG == 36
    float wideWeight = (1.0 - nearCoverage) * wide.a;
    veiledWideLightingDiagnostic.gb = vec2(wideWeight, wideWeight * luminance(wide.rgb));
#endif
    vec3 distant = wide.rgb;
    if (wide.a < 1.0 || requireVolumeDiagnostic) {
        vec3 fallback = veiledSurfaceBlockLight(lightLevels, point, geometricNormal, volume);
        distant = mix(fallback, wide.rgb, wide.a);
    }
    return mix(distant, nearDiffuse, nearCoverage) + evaluation.coveredIndirectOverPi;
}
#endif

#ifdef DIRECTIONAL_LIGHTING
vec3 veiledDirectionalSky(vec3 normalView, vec3 sky, float ao, out vec3 activeLightView,
        out vec3 primary, out vec3 secondary) {
    veiledCelestialDirect(normalView, activeLightView, primary, secondary);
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
