#ifndef VEILED_ATMOSPHERE_MEDIUM_GLSL
#define VEILED_ATMOSPHERE_MEDIUM_GLSL

#include "/lib/atmosphere/environment.glsl"
#include "/lib/atmosphere/transfer.glsl"
#include "/lib/atmosphere/endpoint.glsl"
#include "/lib/atmosphere/immersion.glsl"
#include "/lib/color.glsl"
#ifdef VEILED_FOG
#include "/lib/atmosphere/fog_integrate.glsl"
#endif

float mediumEndpointTransmittance(AtmosphereEndpoint endpoint) {
    if (isEyeInWater == 0) {
#ifdef VEILED_FOG
        return endpointFogTransmittance(endpoint, fogExtinction());
#else
        return 1.0;
#endif
    }
    return isImmersed() ? immersionTransmittance(endpoint.pointView) : 1.0;
}

FogResult integrateMedium(AtmosphereEndpoint endpoint) {
    if (isEyeInWater == 0) {
#ifdef VEILED_FOG
        return integrateFog(endpoint, fogExtinction());
#else
        return clearFog();
#endif
    }
    if (isImmersed()) {
        float transmission = immersionTransmittance(endpoint.pointView);
        vec3 source = toLinear(fogColor);
        return FogResult(source * (1.0 - transmission), transmission, 0.0);
    }
    return clearFog();
}

#endif
