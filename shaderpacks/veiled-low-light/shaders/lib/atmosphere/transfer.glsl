#ifndef VEILED_ATMOSPHERE_TRANSFER_GLSL
#define VEILED_ATMOSPHERE_TRANSFER_GLSL

struct FogResult {
    vec3 radiance;
    float transmittance;
    float signedShaft;
};

struct JointFog {
    FogResult toCloud;
    FogResult toEnd;
};

float absorbedFraction(float opticalDepth) {
    if (opticalDepth < 1e-3) {
        return opticalDepth * (1.0 - opticalDepth * (0.5 - opticalDepth / 6.0));
    }
    return 1.0 - exp(-opticalDepth);
}

FogResult clearFog() {
    return FogResult(vec3(0.0), 1.0, 0.0);
}

vec3 applyAtmosphere(FogResult transfer, vec3 radiance) {
    return transfer.radiance + transfer.transmittance * radiance;
}

#endif
