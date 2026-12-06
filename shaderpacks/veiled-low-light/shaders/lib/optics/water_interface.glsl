#ifndef VEILED_WATER_INTERFACE_GLSL
#define VEILED_WATER_INTERFACE_GLSL

#include "/lib/optics/dielectric.glsl"
#include "/lib/reflection/surface_catalogue.glsl"
#include "/lib/atmosphere/environment.glsl"

struct WaterTransmission {
    vec3 radiance;
    uint status;
    uint exteriorRevision;
    float resolvedWeight;
};

float veiledMediumIor(uint medium) {
    return medium == VEILED_SCENE_MEDIUM_WATER ? veiledWaterIor : 1.0;
}

VeiledDielectricInterface veiledWaterOptics(vec3 incident, vec3 normal, vec3 shadingNormal) {
    if (dot(incident, normal) > 0.0) shadingNormal = -shadingNormal;
    bool leavingWater = isEyeInWater == 1;
    return veiledInterface(incident, shadingNormal, leavingWater ? veiledWaterIor : 1.0,
        leavingWater ? 1.0 : veiledWaterIor);
}

// Mixes the alpha fallback and resolved transmission in premultiplied form; reflection is already Fresnel-weighted.
vec4 veiledComposeWater(vec3 layer, float opacity, float fresnel, WaterTransmission transmission, vec3 reflection) {
    float f = clamp(fresnel, 0.0, 1.0);
    float diffuseCoverage = clamp(opacity, 0.0, 1.0) * (1.0 - f);
    float fallbackCoverage = diffuseCoverage + f;
    vec3 fallbackPremultiplied = diffuseCoverage * layer + reflection;

    bool complete = transmission.status == VEILED_WATER_TRANSMISSION_HIT
        || transmission.status == VEILED_WATER_TRANSMISSION_ENVIRONMENT;
    float weight = complete ? clamp(transmission.resolvedWeight, 0.0, 1.0) : 0.0;
    vec3 resolvedPremultiplied = (1.0 - f) * transmission.radiance + reflection;
    float coverage = mix(fallbackCoverage, 1.0, weight);
    vec3 premultiplied = mix(fallbackPremultiplied, resolvedPremultiplied, weight);
    return vec4(coverage > 0.0 ? premultiplied / coverage : vec3(0.0), coverage);
}

#endif
