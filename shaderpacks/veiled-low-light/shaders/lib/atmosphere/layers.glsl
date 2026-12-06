#ifndef VEILED_ATMOSPHERE_LAYERS_GLSL
#define VEILED_ATMOSPHERE_LAYERS_GLSL

#include "/lib/atmosphere/medium.glsl"
#ifdef VEILED_FOG_VOLUME_ACTIVE
#include "/lib/atmosphere/fog_volume.glsl"

JointFog layeredMedium(AtmosphereEndpoint endpoint, float cloudDistance, out bool sampled, out bool ambientKnown,
        out uint reason) {
#ifdef VEILED_ATMOSPHERE_REFERENCE
    sampled = ambientKnown = false;
    reason = atmosphereDescriptorRejected;
    return integrateMedium(endpoint, cloudDistance);
#else
    JointFog fog;
    sampled = sampleFogVolume(endpoint, cloudDistance, fog, ambientKnown, reason);
    return sampled ? fog : integrateMedium(endpoint, cloudDistance);
#endif
}
#endif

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
    bool hasCloud = validCloudLayer(cloud, endpoint.distanceAlongRay) && cloud.opacity > 0.0;
    float distance = hasCloud ? cloud.distanceAlongRay : 0.0;
#ifdef VEILED_FOG_VOLUME_ACTIVE
    bool sampled, ambientKnown;
    uint reason;
    JointFog fog = layeredMedium(endpoint, distance, sampled, ambientKnown, reason);
#else
    JointFog fog = integrateMedium(endpoint, distance);
#endif
    return hasCloud ? insertRepresentativeCloud(fog, cloud) : fog.toEnd;
}
#endif

#if defined(VEILED_LAYERED_ATMOSPHERE_ACTIVE) && (defined(VEILED_FORWARD_ALPHA) || defined(VEILED_FORWARD_ADDITIVE))
FogResult forwardAtmosphere(vec3 viewPosition, vec2 fragment) {
    AtmosphereEndpoint endpoint = forwardAtmosphereEndpoint(viewPosition, fragment);
#ifdef VEILED_VISIBLE_CLOUDS
    return integrateLayeredAtmosphere(endpoint, integrateVisibleCloud(endpoint));
#elif defined(VEILED_FOG_VOLUME_ACTIVE)
    bool sampled, ambientKnown;
    uint reason;
    return layeredMedium(endpoint, 0.0, sampled, ambientKnown, reason).toEnd;
#else
    return integrateMedium(endpoint);
#endif
}
#endif

#endif
