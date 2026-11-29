#ifndef VEILED_ATMOSPHERE_TRANSFER_GLSL
#define VEILED_ATMOSPHERE_TRANSFER_GLSL

struct FogResult {
    vec3 radiance;
    float transmittance;
    float signedShaft;
};

FogResult clearFog() {
    return FogResult(vec3(0.0), 1.0, 0.0);
}

vec3 applyAtmosphere(FogResult transfer, vec3 radiance) {
    return transfer.radiance + transfer.transmittance * radiance;
}

#endif
