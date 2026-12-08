#ifndef VEILED_DIRECT_SAMPLE_GLSL
#define VEILED_DIRECT_SAMPLE_GLSL

#include "/lib/lighting/units.glsl"
#include "/lib/reflection/surface_catalogue.glsl"

struct DirectLightSample {
    vec3 directionToSource;
    float distance;
    vec3 incidentWeight;
    uint flags;
};

struct DirectLightReceiver {
    vec3 geometricNormal;
    vec3 shadingNormal;
    vec3 outgoing;
    VeiledPhysicalMaterial material;
};

struct DirectLightEvaluation {
    vec3 replacementDiffuseOverPi;
    vec3 coveredSpecularRadiance;
    vec3 coveredIndirectOverPi;
    float replacementWeight;
    uint flags;
    uint actorFlags;
};

struct DirectLightingResult {
    vec3 irradiance;
    vec3 specularRadiance;
    vec3 unresolvedDiffuseUpper;
    vec3 actorFallbackIrradiance;
    vec3 actorFallbackSpecular;
    bool diffuseUpperKnown;
    int resolvedDiffuseTerms;
    uint flags;
    // Rays that kept their unshadowed light; screen receivers accept them, cached consumers do not.
    uint approximateFlags;
};

DirectLightingResult veiledDirectLightSum() {
    return DirectLightingResult(vec3(0.0), vec3(0.0), vec3(0.0), vec3(0.0), vec3(0.0), true, 0, 0u, 0u);
}

DirectLightingResult veiledUnboundedDirectLight(DirectLightingResult result, uint flags) {
    result.flags |= flags;
    result.diffuseUpperKnown = false;
    return result;
}

DirectLightingResult veiledIncompleteDirectLight(uint flags) {
    return veiledUnboundedDirectLight(veiledDirectLightSum(), flags);
}

#endif
