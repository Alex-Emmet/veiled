#ifndef VEILED_ATMOSPHERE_LAYERS_GLSL
#define VEILED_ATMOSPHERE_LAYERS_GLSL

#include "/lib/atmosphere/medium.glsl"

#ifdef VEILED_VISIBLE_CLOUDS
#include "/lib/atmosphere/cloud_integrate.glsl"

bool validCloudLayer(CloudResult cloud, float endpointDistance) {
    vec4 contribution = vec4(cloud.premultiplied, cloud.opacity);
    return !any(isnan(contribution)) && !any(isinf(contribution))
        && cloud.opacity >= 0.0 && cloud.opacity <= 1.0
        && cloud.distanceAlongRay >= 0.0 && cloud.distanceAlongRay <= endpointDistance;
}

FogResult insertRepresentativeCloud(JointFog fog, CloudResult cloud) {
    FogResult toEnd = fog.toEnd;
    if (cloud.opacity <= 0.0) return toEnd;

    FogResult toCloud = fog.toCloud;
    float throughCloud = 1.0 - cloud.opacity;
    return FogResult(
        throughCloud * toEnd.radiance
            + cloud.opacity * toCloud.radiance
            + toCloud.transmittance * cloud.premultiplied,
        throughCloud * toEnd.transmittance,
        throughCloud * toEnd.signedShaft + cloud.opacity * toCloud.signedShaft
    );
}
FogResult integrateLayeredAtmosphere(AtmosphereEndpoint endpoint, CloudResult cloud) {
    if (!validCloudLayer(cloud, endpoint.distanceAlongRay) || cloud.opacity <= 0.0) {
        return integrateMedium(endpoint);
    }
    return insertRepresentativeCloud(integrateMedium(endpoint, cloud.distanceAlongRay), cloud);
}
#endif

#if defined(VEILED_FORWARD_ALPHA) || defined(VEILED_FORWARD_ADDITIVE)
FogResult forwardAtmosphere(vec3 viewPosition, vec2 fragment) {
    AtmosphereEndpoint endpoint = forwardAtmosphereEndpoint(viewPosition, fragment);
#ifdef VEILED_VISIBLE_CLOUDS
    return integrateLayeredAtmosphere(endpoint, integrateVisibleCloud(endpoint));
#else
    return integrateMedium(endpoint);
#endif
}
#endif

#endif
