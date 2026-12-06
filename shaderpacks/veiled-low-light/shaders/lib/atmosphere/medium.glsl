#ifndef VEILED_ATMOSPHERE_MEDIUM_GLSL
#define VEILED_ATMOSPHERE_MEDIUM_GLSL

#include "/lib/atmosphere/environment.glsl"
#include "/lib/atmosphere/transfer.glsl"
#include "/lib/atmosphere/endpoint.glsl"
#include "/lib/atmosphere/immersion.glsl"
#include "/lib/color.glsl"
#include "/lib/optics/water_primary.glsl"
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

JointFog integrateMedium(AtmosphereEndpoint endpoint, float cloudDistance) {
    if (isEyeInWater == 0) {
#ifdef VEILED_FOG
        return integrateFog(endpoint, fogExtinction(), cloudDistance);
#endif
    }
    FogResult fog = clearFog();
    if (isEyeInWater == 1) {
        VeiledPrimaryWater water = veiledPrimaryWater(endpoint.pointView);
        fog = water.transfer;
    } else if (isImmersed()) {
        fog.transmittance = immersionTransmittance(endpoint.pointView);
        fog.radiance = toLinear(fogColor) * (1.0 - fog.transmittance);
    }
    return JointFog(clearFog(), fog);
}

FogResult integrateMedium(AtmosphereEndpoint endpoint) {
    return integrateMedium(endpoint, 0.0).toEnd;
}

#endif
