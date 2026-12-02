#ifndef VEILED_DEPTHRAY_GLSL
#define VEILED_DEPTHRAY_GLSL

#include "/lib/pipeline/depth.glsl"

vec2 projectRayPoint(vec3 point) {
    vec4 projected = gbufferProjection * vec4(point, 1.0);
    if (projected.w <= 0.0) return vec2(-1.0);

    return projected.xy / projected.w * 0.5 + 0.5 + taaCurrentJitterUv();
}

float rayDepthGap(vec3 point, vec2 coord, out bool known) {
    ivec2 extent = textureSize(depthtex2, 0);
    ivec2 pixel = ivec2(floor(coord * vec2(extent)));
    known = all(greaterThanEqual(pixel, ivec2(0))) && all(lessThan(pixel, extent));
    if (!known) return 0.0;

    float opaque = texelFetch(depthtex2, pixel, 0).r;
    float front = texelFetch(depthtex0, pixel, 0).r;
    known = abs(front - opaque) <= surfaceDepthIdentityTolerance;
    if (opaque >= 1.0 || !known) return -1.0;

    vec2 center = (vec2(pixel) + 0.5) / vec2(extent);
    return viewPointAtDepth(center, opaque).z - point.z;
}

float projectedRayDistance(float t, float limit, float startW, float endW) {
    return limit * t * startW / mix(endW, startW, t);
}

#endif
