#ifndef VEILED_TEMPORAL_JITTER_GLSL
#define VEILED_TEMPORAL_JITTER_GLSL

#ifdef VEILED_TAA_ACTIVE
#include "/lib/pipeline/host.glsl"

uniform vec4 veiledTaaJitterUv;
uniform bool veiledTaaView;
uniform bool veiledTaaConsecutive;
uniform vec2 veiledTaaEpoch;
#endif

bool taaActiveView() {
#ifdef VEILED_TAA_ACTIVE
    return veiledHostCompatible() && veiledTaaView && any(notEqual(veiledTaaEpoch, vec2(0.0)));
#else
    return false;
#endif
}

vec2 taaCurrentJitterUv() {
#ifdef VEILED_TAA_ACTIVE
    if (taaActiveView()) return veiledTaaJitterUv.xy;
#endif
    return vec2(0.0);
}

#endif
