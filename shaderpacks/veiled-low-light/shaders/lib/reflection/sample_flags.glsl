#ifndef VEILED_REFLECTION_SAMPLE_FLAGS_GLSL
#define VEILED_REFLECTION_SAMPLE_FLAGS_GLSL

#include "/lib/pipeline/generated_contract.glsl"

const uint veiledReflectionReuseMask = VEILED_REFLECTION_HISTORY_ELIGIBLE | VEILED_REFLECTION_SPATIAL_ELIGIBLE;

uint veiledReflectionSampleFlags(float encoded) {
    if (isnan(encoded) || isinf(encoded) || encoded < 0.0
            || encoded > float(VEILED_REFLECTION_FLAG_MASK) || encoded != floor(encoded)) return 0u;

    uint flags = uint(encoded);
    if ((flags & VEILED_REFLECTION_SAMPLE_COMPLETE) == 0u) return 0u;
    return flags;
}

bool veiledReflectionHistoryEligible(float encoded) {
    return (veiledReflectionSampleFlags(encoded) & VEILED_REFLECTION_HISTORY_ELIGIBLE) != 0u;
}

bool veiledReflectionSpatialEligible(float encoded) {
    return (veiledReflectionSampleFlags(encoded) & VEILED_REFLECTION_SPATIAL_ELIGIBLE) != 0u;
}

#endif
