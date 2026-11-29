#ifndef VEILED_ATMOSPHERE_ENDPOINT_GLSL
#define VEILED_ATMOSPHERE_ENDPOINT_GLSL

#include "/lib/pipeline/depth.glsl"
#include "/lib/atmosphere/environment.glsl"
#include "/lib/atmosphere/sampling.glsl"

#ifdef VEILED_LAYERED_ATMOSPHERE_ACTIVE
#include "/lib/cloud/constants.glsl"
uniform sampler2D depthtex1;
#define ATMOSPHERE_DEPTH depthtex1
#else
#define ATMOSPHERE_DEPTH depthtex0
#endif

uniform float far;

struct AtmosphereEndpoint {
    ivec2 pixel;
    vec2 fullUv;
    float rawDepth;
    vec3 pointView;
    vec3 directionView;
    float distanceAlongRay;
    vec2 guide;
};

AtmosphereEndpoint atmosphereEndpoint(sampler2D depthBuffer, ivec2 pixel) {
    ivec2 fullExtent = textureSize(depthBuffer, 0);
    pixel = clamp(pixel, ivec2(0), fullExtent - 1);

    AtmosphereEndpoint endpoint;
    endpoint.pixel = pixel;
    endpoint.fullUv = (vec2(pixel) + 0.5) / vec2(fullExtent);
    endpoint.rawDepth = texelFetch(depthBuffer, pixel, 0).r;

    bool sky = endpoint.rawDepth >= 1.0;
    // A finite intermediate depth supplies a perspective ray
    // even if a future projection has an infinite far plane.
    endpoint.directionView = normalize(
        viewPointAtDepth(endpoint.fullUv, 0.5)
    );

#ifdef VEILED_LAYERED_ATMOSPHERE_ACTIVE
    float skyDistance = isEyeInWater == 0 ? max(far, cloudTraceLimit) : far;
#else
    float skyDistance = far;
#endif
    endpoint.pointView = sky
        ? endpoint.directionView * skyDistance
        : viewPointAtDepth(endpoint.fullUv, endpoint.rawDepth);
    endpoint.distanceAlongRay = sky ? skyDistance : length(endpoint.pointView);

    endpoint.guide = vec2(
        sky ? 0.0 : log2(1.0 + max(-endpoint.pointView.z, 0.0)),
        sky ? 1.0 : 0.0
    );

    return endpoint;
}

bool selectedFullPixel(vec2 lowFragment, ivec2 lowExtent, out ivec2 fullPixel) {
    ivec2 fullExtent = textureSize(ATMOSPHERE_DEPTH, 0);
    if (!atmosphereSamplingFits(fullExtent, lowExtent)) return false;

    ivec2 lowPixel = clamp(ivec2(lowFragment), ivec2(0), lowExtent - 1);
    fullPixel = atmosphereSourcePixel(lowPixel, fullExtent, lowExtent);
    return true;
}

#ifdef VEILED_LAYERED_ATMOSPHERE_ACTIVE
AtmosphereEndpoint forwardAtmosphereEndpoint(vec3 pointView, vec3 fragment) {
    AtmosphereEndpoint endpoint;
    endpoint.pixel = ivec2(fragment.xy);
    endpoint.fullUv = fragment.xy / vec2(textureSize(depthtex1, 0));
    endpoint.rawDepth = fragment.z;
    endpoint.pointView = pointView;
    endpoint.distanceAlongRay = length(pointView);
    endpoint.directionView = endpoint.distanceAlongRay > 0.0
        ? pointView / endpoint.distanceAlongRay : vec3(0.0, 0.0, -1.0);
    endpoint.guide = vec2(log2(1.0 + max(-pointView.z, 0.0)), 0.0);
    return endpoint;
}
#endif

#endif
