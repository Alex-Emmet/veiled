#ifndef VEILED_SHADOW_FILTER_GLSL
#define VEILED_SHADOW_FILTER_GLSL

#include "/lib/shadow/projection.glsl"
#include "/lib/shadow/coverage.glsl"

uniform sampler2D shadowtex0;

bool shadowReceiverGradient(vec3 dx, vec3 dy, out vec2 gradient) {
    float determinant = dx.x * dy.y - dx.y * dy.x;
    float scale = length(dx.xy) * length(dy.xy);
    gradient = vec2(0.0);
    if (scale <= 0.0 || abs(determinant) <= 0.002 * scale) return false;

    gradient = vec2(dx.z * dy.y - dy.z * dx.y, dx.x * dy.z - dy.x * dx.z)
        / determinant;
    return !any(isnan(gradient)) && !any(isinf(gradient));
}

float shadowMapCoverage(vec3 anchor, vec2 extent, float radius) {
    if (anchor.z <= 0.0 || anchor.z >= 1.0) return 0.0;
    vec2 support = vec2(radius + 1.0) / extent;
    vec2 edge = min(anchor.xy, 1.0 - anchor.xy) - support;
    if (any(lessThanEqual(edge, vec2(0.0)))) return 0.0;

    float margin = 1.0;
    for (int y = -1; y <= 1; y += 2) {
        for (int x = -1; x <= 1; x += 2) {
            vec2 raw;
            if (!unwarpShadowNdc(2.0 * (anchor.xy + vec2(x, y) * support) - 1.0, raw)) return 0.0;
            margin = min(margin, 1.0 - max(abs(raw.x), abs(raw.y)));
        }
    }
    return smoothstep(0.0, 0.06, min(margin, 2.0 * min(edge.x, edge.y)))
        * smoothstep(0.0, 0.025, min(anchor.z, 1.0 - anchor.z));
}

float compareShadowTexel(ivec2 pixel, vec2 extent, vec3 anchor, vec2 gradient, float allowance) {
    vec2 center = (vec2(pixel) + 0.5) / extent;
    float depth = anchor.z + dot(gradient, center - anchor.xy);
    return step(depth - allowance, texelFetch(shadowtex0, pixel, 0).r);
}

float shadowLobe(vec2 sampleUv, vec2 extent, vec3 anchor, vec2 gradient, float allowance) {
    vec2 texel = sampleUv * extent - 0.5;
    ivec2 first = ivec2(floor(texel));
    vec2 fraction = fract(texel);

    float lo = mix(compareShadowTexel(first, extent, anchor, gradient, allowance),
        compareShadowTexel(first + ivec2(1, 0), extent, anchor, gradient, allowance), fraction.x);
    float hi = mix(compareShadowTexel(first + ivec2(0, 1), extent, anchor, gradient, allowance),
        compareShadowTexel(first + ivec2(1, 1), extent, anchor, gradient, allowance), fraction.x);
    return mix(lo, hi, fraction.y);
}

float filterShadow(vec3 anchor, vec2 gradient, bool gradientValid, float facing, float phase) {
    vec2 extent = vec2(textureSize(shadowtex0, 0));
    const float allowance = 2.0 / 65535.0;
#if SHADOW_FILTER_QUALITY == 0
    const int pairs = 0;
#else
    const int pairs = SHADOW_FILTER_QUALITY * 2;
#endif
    float radius = pairs > 0 && gradientValid ? 1.75 : 0.0;
    float coverage = shadowMapCoverage(anchor, extent, radius);
    if (coverage <= 0.0) return 1.0;

    float visibility = 0.0;
    if (!gradientValid) {
        visibility = compareShadowTexel(ivec2(anchor.xy * extent), extent, anchor, vec2(0.0), allowance);
    } else if (pairs == 0) {
        visibility = shadowLobe(anchor.xy, extent, anchor, gradient, allowance);
    } else {
        vec2 texelGradient = gradient / extent;
        float gradientLength = length(texelGradient);
        vec2 depthAxis = gradientLength > 0.0 ? texelGradient / gradientLength : vec2(0.0);
        for (int i = 0; i < pairs; ++i) {
            float angle = phase + 2.39996323 * float(i);
            vec2 offset = vec2(cos(angle), sin(angle)) * radius
                * sqrt((float(i) + 0.5) / float(max(pairs, 1)));
            offset -= depthAxis * dot(offset, depthAxis) * (1.0 - facing);
            offset /= extent;
            visibility += shadowLobe(anchor.xy + offset, extent, anchor, gradient, allowance);
            visibility += shadowLobe(anchor.xy - offset, extent, anchor, gradient, allowance);
        }
        visibility /= float(max(2 * pairs, 1));
    }
    return mix(1.0, visibility, coverage);
}

float fogShadowVisibility(vec3 rawNdc, vec3 playerPosition, float fallback) {
    vec3 anchor = shadowUvDepthFromRawNdc(rawNdc);
    vec2 extent = vec2(textureSize(shadowtex0, 0));
    float coverage = shadowMapCoverage(anchor, extent, 0.0) * shadowCasterCoverage(playerPosition);
    if (coverage <= 0.0) return fallback;

    return mix(fallback, shadowLobe(anchor.xy, extent, anchor, vec2(0.0), 0.00035), coverage);
}

#endif
