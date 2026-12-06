#ifndef VEILED_ENVIRONMENT_RAY_GLSL
#define VEILED_ENVIRONMENT_RAY_GLSL

#include "/lib/atmosphere/sky.glsl"
#include "/lib/atmosphere/layers.glsl"
#include "/lib/scene/hit.glsl"

bool veiledAirPrefixCloudClear(vec3 origin, vec3 direction, float distanceLimit) {
#ifdef VEILED_VISIBLE_CLOUDS
    CloudLayer layer = cloudLayer();
    float height = cloudFramePointFromPlayer(origin).y;
    return layer.density <= 0.0 || height >= layer.base + layer.thickness
        || height + distanceLimit * direction.y <= layer.base;
#else
    return true;
#endif
}

FogResult veiledExteriorAir(vec3 origin, vec3 direction, float distanceLimit) {
#ifdef VEILED_FOG
    float height = cloudFramePointFromPlayer(origin).y;
    float depth = fogExtinction() * fogPathLength(distanceLimit, height, direction.y);
    return FogResult(0.12 * skyIrradiance() * absorbedFraction(depth), exp(-depth), 0.0);
#else
    return clearFog();
#endif
}

bool veiledEnvironmentRadiance(VeiledSceneHit hit, vec3 origin, vec3 direction, float angularFootprint,
        uint analyticalEmitters, out vec3 radiance) {
    radiance = vec3(0.0);
    if (hit.status != VEILED_TRACE_ENVIRONMENT_ESCAPE || hit.exteriorRevision == VEILED_SCENE_EXTERIOR_UNAVAILABLE
            || hit.incidentMedium != VEILED_SCENE_MEDIUM_AIR) return false;

    // The captured prefix owns [ray start, hit.distance]. This interval starts at the certified exit.
    vec3 exitPoint = origin + hit.distance * direction;
    float limit = far;
#ifdef VEILED_VISIBLE_CLOUDS
    limit = max(limit, cloudTraceLimit);
#endif
    limit = max(0.0, limit - hit.distance);
    FogResult transfer = veiledExteriorAir(exitPoint, direction, limit);
#ifdef VEILED_VISIBLE_CLOUDS
    CloudResult cloud = integrateAirCloudRay(exitPoint, direction, limit);
    if (!validCloudLayer(cloud, limit)) return false;
    if (cloud.opacity > 0.0) {
        FogResult toCloud = veiledExteriorAir(exitPoint, direction, cloud.distanceAlongRay);
        transfer = insertRepresentativeCloud(JointFog(toCloud, transfer), cloud);
    }
#endif
    // Sky returns incoming linear radiance. The caller owns the BRDF and interface throughput.
    float angle = clamp(angularFootprint, 0.0, 0.02);
    float sunWidth = sin(radians(3.0)) * angle + 0.5 * angle * angle;
    float moonWidth = angle / sin(radians(2.7));
    vec3 sky = evaluateSkyRadiance(direction, sunWidth, moonWidth, veiledSkyCelestialDiscs & ~analyticalEmitters, true);
    radiance = applyAtmosphere(transfer, sky);
    return !any(isnan(radiance)) && !any(isinf(radiance));
}

#endif
