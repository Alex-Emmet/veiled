#ifndef VEILED_WATER_INTERFACE_GLSL
#define VEILED_WATER_INTERFACE_GLSL

#include "/lib/optics/dielectric.glsl"
#include "/lib/reflection/surface_catalogue.glsl"
#include "/lib/atmosphere/environment.glsl"

struct WaterTransmission {
    vec3 radiance;
    uint status;
    uint exteriorRevision;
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

vec4 veiledComposeWater(vec3 layer, float opacity, float fresnel, WaterTransmission transmission, vec3 reflection) {
    float transmissionWeight = 1.0 - fresnel;
    if (transmission.status == VEILED_WATER_TRANSMISSION_HIT || transmission.status == VEILED_WATER_TRANSMISSION_ENVIRONMENT) {
        return vec4(transmissionWeight * transmission.radiance + reflection, 1.0);
    }

    float diffuseCoverage = opacity * transmissionWeight;
    float coverage = diffuseCoverage + fresnel;
    vec3 premultiplied = diffuseCoverage * layer + reflection;
    return vec4(coverage > 0.0 ? premultiplied / coverage : vec3(0.0), coverage);
}

#endif
