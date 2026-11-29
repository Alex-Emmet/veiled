#ifndef VEILED_ATMOSPHERE_MEDIUM_GLSL
#define VEILED_ATMOSPHERE_MEDIUM_GLSL

#include "/lib/atmosphere/environment.glsl"
#include "/lib/atmosphere/transfer.glsl"
#include "/lib/atmosphere/endpoint.glsl"
#include "/lib/pipeline/coordinates.glsl"
#include "/lib/color.glsl"
#ifdef VEILED_FOG
#include "/lib/atmosphere/fog_integrate.glsl"
#endif

float rangeFogTransmittance(float distance, float start, float end) {
    if (end <= start) return distance < start ? 1.0 : 0.0;
    return 1.0 - smoothstep(start, end, distance);
}

float mediumRangeDistance(AtmosphereEndpoint endpoint) {
    vec3 delta = playerPointFromView(endpoint.pointView)
        - playerPointFromView(vec3(0.0));
    // Pinned Iris reports -1 for deferred fog shape and 1 for geometry fog.
    return fogShape != 0
        ? max(length(delta.xz), abs(delta.y))
        : length(delta);
}

float nonAirTransmittance(AtmosphereEndpoint endpoint) {
    if (isEyeInWater == 1) {
        float extinction = 0.065 * (UNDERWATER_FOG_STRENGTH / 100.0);
        return exp(-extinction * endpoint.distanceAlongRay);
    }
    return rangeFogTransmittance(
        mediumRangeDistance(endpoint), fogStart, fogEnd
    );
}

float mediumEndpointTransmittance(AtmosphereEndpoint endpoint) {
    if (isEyeInWater == 0) {
#ifdef VEILED_FOG
        return endpointFogTransmittance(endpoint, fogExtinction());
#else
        return 1.0;
#endif
    }
    if (isEyeInWater == 1 || isEyeInWater == 2 || isEyeInWater == 3) {
        return nonAirTransmittance(endpoint);
    }
    return 1.0;
}

FogResult integrateMedium(AtmosphereEndpoint endpoint) {
    if (isEyeInWater == 0) {
#ifdef VEILED_FOG
        return integrateFog(endpoint, fogExtinction());
#else
        return clearFog();
#endif
    }
    if (isEyeInWater == 1 || isEyeInWater == 2 || isEyeInWater == 3) {
        float transmission = mediumEndpointTransmittance(endpoint);
        vec3 source = toLinear(fogColor);
        return FogResult(source * (1.0 - transmission), transmission, 0.0);
    }
    return clearFog();
}

#endif
