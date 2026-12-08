#ifndef VEILED_CELESTIAL_SHADOW_GLSL
#define VEILED_CELESTIAL_SHADOW_GLSL

#include "/lib/shadow/filter.glsl"
#include "/lib/shadow/bias.glsl"
#include "/lib/pipeline/generated_runtime_parameters.glsl"

vec3 celestialMapVisibility(vec3 position, vec3 normal, vec3 light, vec3 raster,
        vec3 dx, vec3 dy, vec3 shadowDx, vec3 shadowDy, vec3 center, bool fullCube,
        float phase, out bool gradientValid, out vec3 biasDebug) {
    biasDebug = vec3(0.0);
    vec2 gradient;
    gradientValid = shadowReceiverGradient(shadowDx, shadowDy, gradient);
    float facing = clamp(dot(normal, light), 0.0, 1.0);
    if (facing <= 0.0) return vec3(1.0);

    float texel = shadowWorldTexel(raster.xy);
    float coverage = shadowCasterCoverage(position);
    if (texel <= 0.0 || coverage <= 0.0) return vec3(1.0);

    float normalOffset = texel * veiledShadowNormalBiasValue() * sqrt(1.0 - facing * facing);
    float lightOffset = texel * SHADOW_LIGHT_BIAS_TEXELS;
    vec3 offset = normal * normalOffset + light * lightOffset;
    float scale = min(1.0, 0.12 / max(length(offset), 1e-6));
    offset *= scale;
    biasDebug.xy = vec2(normalOffset, lightOffset) * scale / 0.12;
    vec3 anchor = raster + projectPlayerToShadow(position + offset) - projectPlayerToShadow(position);
    if (fullCube && gradientValid) {
        vec3 inset = shadowFaceInset(center - position, normal, texel, dx, dy, shadowDx, shadowDy);
        anchor += inset;
        biasDebug.z = length(inset.xy * vec2(textureSize(shadowtex0, 0))) / 0.35;
    }
    return mix(vec3(1.0), filterShadow(anchor, gradient, gradientValid, facing, phase, texel), coverage);
}

#endif
