#ifndef VEILED_ATMOSPHERE_LAYERS_GLSL
#define VEILED_ATMOSPHERE_LAYERS_GLSL

#include "/lib/atmosphere/medium.glsl"

#ifdef VEILED_VISIBLE_CLOUDS
#include "/lib/atmosphere/cloud_integrate.glsl"

FogResult insertRepresentativeCloud(
    AtmosphereEndpoint endpoint, FogResult toEnd, CloudResult cloud
) {
    if (cloud.opacity <= 0.0) return toEnd;

    AtmosphereEndpoint cloudEndpoint = endpoint;
    cloudEndpoint.distanceAlongRay = cloud.distanceAlongRay;
    cloudEndpoint.pointView = endpoint.directionView * cloud.distanceAlongRay;
    FogResult toCloud = integrateMedium(cloudEndpoint);

    float throughCloud = 1.0 - cloud.opacity;
    return FogResult(
        throughCloud * toEnd.radiance
            + cloud.opacity * toCloud.radiance
            + toCloud.transmittance * cloud.premultiplied,
        throughCloud * toEnd.transmittance,
        throughCloud * toEnd.signedShaft + cloud.opacity * toCloud.signedShaft
    );
}
#endif

#if defined(VEILED_FORWARD_ALPHA) || defined(VEILED_FORWARD_ADDITIVE)
FogResult forwardAtmosphere(vec3 viewPosition, vec2 fragment) {
    AtmosphereEndpoint endpoint = forwardAtmosphereEndpoint(viewPosition, fragment);
    FogResult transfer = integrateMedium(endpoint);
#ifdef VEILED_VISIBLE_CLOUDS
    transfer = insertRepresentativeCloud(endpoint, transfer, integrateVisibleCloud(endpoint));
#endif
    return transfer;
}
#endif

#endif
