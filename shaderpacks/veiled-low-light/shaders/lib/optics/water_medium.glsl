#ifndef VEILED_WATER_MEDIUM_GLSL
#define VEILED_WATER_MEDIUM_GLSL

#include "/lib/atmosphere/transfer.glsl"
#include "/lib/pipeline/generated_runtime_parameters.glsl"

vec3 veiledWaterSource(vec3 incidentIrradiance) {
    return vec3(0.05, 0.17, 0.25) * max(incidentIrradiance, vec3(0.0));
}

FogResult veiledWaterSegment(float distance, vec3 incidentIrradiance) {
    float tau = max(distance, 0.0) * max(waterExtinctionCoefficient(), 0.0);
    return FogResult(veiledWaterSource(incidentIrradiance) * absorbedFraction(tau), exp(-tau), 0.0);
}

#endif
