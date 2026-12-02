#ifndef VEILED_DIRECT_SAMPLE_GLSL
#define VEILED_DIRECT_SAMPLE_GLSL

#include "/lib/lighting/units.glsl"
#include "/lib/reflection/surface_catalogue.glsl"

struct DirectLightSample {
    vec3 directionToSource;
    float distance;
    vec3 incidentWeight;
    uvec4 emitterKey;
    uint flags;
};

struct DirectLightReceiver {
    vec3 geometricNormal;
    vec3 shadingNormal;
    vec3 outgoing;
    VeiledPhysicalMaterial material;
};

struct DirectLightingResult {
    vec3 irradiance;
    vec3 specularRadiance;
    uint flags;
};

DirectLightingResult veiledIncompleteDirectLight(uint flags) {
    return DirectLightingResult(vec3(0.0), vec3(0.0), flags);
}

#endif
