#ifndef VEILED_SHADOW_PROJECTION_GLSL
#define VEILED_SHADOW_PROJECTION_GLSL

#include "/lib/options.glsl"

uniform mat4 shadowModelView;
uniform mat4 shadowProjection;

vec2 warpShadowNdc(vec2 raw) {
    return raw / (1.0 - SHADOW_WARP_STRENGTH + SHADOW_WARP_STRENGTH * length(raw));
}

bool unwarpShadowNdc(vec2 warped, out vec2 raw) {
    float denominator = 1.0 - SHADOW_WARP_STRENGTH * length(warped);
    raw = warped * ((1.0 - SHADOW_WARP_STRENGTH) / max(denominator, 1e-6));
    return denominator > 0.0 && all(lessThanEqual(abs(raw), vec2(1.0)));
}

vec3 shadowUvDepthFromRawNdc(vec3 raw) {
    return vec3(warpShadowNdc(raw.xy), raw.z) * 0.5 + 0.5;
}

vec3 projectPlayerToShadow(vec3 position) {
    vec4 clip = shadowProjection * shadowModelView * vec4(position, 1.0);
    return shadowUvDepthFromRawNdc(clip.xyz / clip.w);
}

#endif
