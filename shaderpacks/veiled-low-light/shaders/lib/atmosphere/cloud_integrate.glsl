#ifndef VEILED_CLOUD_INTEGRATE_GLSL
#define VEILED_CLOUD_INTEGRATE_GLSL

#include "/lib/pipeline/coordinates.glsl"
#include "/lib/clouds.glsl"
#include "/lib/atmosphere/endpoint.glsl"

CloudResult integrateAirCloudRay(vec3 origin, vec3 worldDirection, float distanceLimit) {
    if (!hasSkylight) return clearCloud();
    CloudLayer layer = cloudLayer();
    bool lunar;
    vec3 lightView = skyLightDirection(lunar);
    return visibleCloud(
        layer,
        cloudFramePointFromPlayer(origin),
        worldDirection,
        distanceLimit,
        worldDirectionFromView(lightView),
        lunar ? moonIrradiance() : sunIrradiance(worldDirectionFromView(sunPosition).y)
    );
}

CloudResult integrateVisibleCloud(AtmosphereEndpoint endpoint) {
    if (isEyeInWater != 0) return clearCloud();
    float distanceLimit = endpoint.distanceAlongRay;
#ifndef VEILED_LAYERED_ATMOSPHERE_ACTIVE
    if (endpoint.sky) distanceLimit = cloudTraceLimit;
#endif
    return integrateAirCloudRay(playerPointFromView(vec3(0.0)), worldDirectionFromView(endpoint.directionView), distanceLimit);
}

#endif
