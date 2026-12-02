#ifndef VEILED_CLOUD_INTEGRATE_GLSL
#define VEILED_CLOUD_INTEGRATE_GLSL

#include "/lib/pipeline/coordinates.glsl"
#include "/lib/clouds.glsl"
#include "/lib/atmosphere/endpoint.glsl"

CloudResult integrateVisibleCloud(AtmosphereEndpoint endpoint) {
    if (!hasSkylight || isEyeInWater != 0) return clearCloud();
    CloudLayer layer = cloudLayer();
    bool lunar;
    vec3 lightView = skyLightDirection(lunar);
    float distanceLimit = endpoint.distanceAlongRay;
#ifndef VEILED_LAYERED_ATMOSPHERE_ACTIVE
    if (endpoint.sky) distanceLimit = cloudTraceLimit;
#endif

    return visibleCloud(
        layer,
        cloudFramePointFromView(vec3(0.0)),
        worldDirectionFromView(endpoint.directionView),
        distanceLimit,
        worldDirectionFromView(lightView),
        lunar ? moonIrradiance() : sunIrradiance(worldDirectionFromView(sunPosition).y)
    );
}

#endif
