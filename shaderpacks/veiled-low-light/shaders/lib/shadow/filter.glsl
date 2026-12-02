#ifndef VEILED_SHADOW_FILTER_GLSL
#define VEILED_SHADOW_FILTER_GLSL

#include "/lib/shadow/projection.glsl"
#include "/lib/shadow/coverage.glsl"
#include "/lib/shadow/celestial_layers.glsl"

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

float shadowReceiverDepth(ivec2 pixel, vec2 extent, vec3 anchor, vec2 gradient) {
    vec2 center = (vec2(pixel) + 0.5) / extent;
    return anchor.z + dot(gradient, center - anchor.xy);
}

vec4 compareShadowTexel(ivec2 pixel, vec2 extent, vec3 anchor, vec2 gradient,
        float allowance, bool celestial, inout bool complete) {
    float depth = shadowReceiverDepth(pixel, extent, anchor, gradient) - allowance;
    if (depth > texelFetch(shadowtex0, pixel, 0).r) return vec4(0.0);
#ifdef VEILED_COLORED_CELESTIAL_SHADOWS_ACTIVE
    if (celestial) {
        bool supported;
        vec3 transmission = celestialLayerTransmission(pixel, depth, supported);
        complete = complete && supported;
        return vec4(transmission, 1.0);
    }
#endif
    return vec4(1.0);
}

vec4 shadowLobe(vec2 sampleUv, vec2 extent, vec3 anchor, vec2 gradient,
        float allowance, bool celestial, inout bool complete) {
    vec2 texel = sampleUv * extent - 0.5;
    ivec2 first = ivec2(floor(texel));
    vec2 fraction = fract(texel);

    vec4 a = compareShadowTexel(first, extent, anchor, gradient, allowance, celestial, complete);
    vec4 b = compareShadowTexel(first + ivec2(1, 0), extent, anchor, gradient, allowance, celestial, complete);
    vec4 c = compareShadowTexel(first + ivec2(0, 1), extent, anchor, gradient, allowance, celestial, complete);
    vec4 d = compareShadowTexel(first + ivec2(1, 1), extent, anchor, gradient, allowance, celestial, complete);
    return mix(mix(a, b, fraction.x), mix(c, d, fraction.x), fraction.y);
}

#ifdef VEILED_VARIABLE_PENUMBRA_ACTIVE
float shadowPenumbraRadius(vec3 anchor, vec2 extent, vec2 gradient, float worldTexel,
        float phase, float allowance, float fallbackRadius) {
    const int blockerSamples = 8;
    const float searchRadius = 5.0;
    if (shadowMapCoverage(anchor, extent, searchRadius) < 1.0) return fallbackRadius;

    float separation = 0.0;
    int blockers = 0;
    for (int i = 0; i < blockerSamples; ++i) {
        float angle = phase + 2.39996323 * float(i);
        float radius = searchRadius * sqrt(float(i) / float(blockerSamples - 1));
        ivec2 pixel = ivec2(floor(anchor.xy * extent + radius * vec2(cos(angle), sin(angle))));
        float delta = shadowReceiverDepth(pixel, extent, anchor, gradient) - texelFetch(shadowtex0, pixel, 0).r;
        if (delta <= allowance) continue;
        separation += delta;
        ++blockers;
    }
    if (blockers == 0) return fallbackRadius;

    float depthScale = abs(shadowProjection[2][2]);
    float lightDistance = 2.0 * separation / (float(blockers) * depthScale);
    float radius = lightDistance * tan(radians(3.0)) / worldTexel;
    return clamp(radius, 0.5, 6.0);
}
#endif

vec3 filterShadow(vec3 anchor, vec2 gradient, bool gradientValid, float facing, float phase, float worldTexel) {
    vec2 extent = vec2(textureSize(shadowtex0, 0));
    const float allowance = 2.0 / 65535.0;
#if SHADOW_FILTER_QUALITY == 0
    const int pairs = 0;
#else
    const int pairs = SHADOW_FILTER_QUALITY * 2;
#endif
    float radius = pairs > 0 && gradientValid ? 1.75 : 0.0;
#ifdef VEILED_VARIABLE_PENUMBRA_ACTIVE
    if (radius > 0.0 && worldTexel > 0.0 && abs(shadowProjection[2][2]) > 1e-8) {
        radius = shadowPenumbraRadius(anchor, extent, gradient, worldTexel, phase, allowance, radius);
    }
#endif
    float coverage = shadowMapCoverage(anchor, extent, radius);
    if (coverage <= 0.0) return vec3(1.0);

    bool complete = true;
    vec4 visibility = vec4(0.0);
    if (!gradientValid) {
        visibility = compareShadowTexel(ivec2(anchor.xy * extent), extent, anchor, vec2(0.0), allowance, true, complete);
    } else if (pairs == 0) {
        visibility = shadowLobe(anchor.xy, extent, anchor, gradient, allowance, true, complete);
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
            visibility += shadowLobe(anchor.xy + offset, extent, anchor, gradient, allowance, true, complete);
            visibility += shadowLobe(anchor.xy - offset, extent, anchor, gradient, allowance, true, complete);
        }
        visibility /= float(max(2 * pairs, 1));
    }
    return mix(vec3(1.0), complete ? visibility.rgb : vec3(visibility.a), coverage);
}

float fogShadowVisibility(vec3 rawNdc, vec3 playerPosition, float fallback) {
    vec3 anchor = shadowUvDepthFromRawNdc(rawNdc);
    vec2 extent = vec2(textureSize(shadowtex0, 0));
    float coverage = shadowMapCoverage(anchor, extent, 0.0) * shadowCasterCoverage(playerPosition);
    if (coverage <= 0.0) return fallback;

    bool complete = true;
    return mix(fallback, shadowLobe(anchor.xy, extent, anchor, vec2(0.0), 0.00035, false, complete).a, coverage);
}

#endif
