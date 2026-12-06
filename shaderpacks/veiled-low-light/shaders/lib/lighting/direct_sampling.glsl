#ifndef VEILED_DIRECT_SAMPLING_GLSL
#define VEILED_DIRECT_SAMPLING_GLSL

#include "/lib/options.glsl"

struct DirectSamplingPolicy {
    int terrainSamples;
    uint phase;
};

DirectSamplingPolicy veiledReferenceDirectSampling() {
    return DirectSamplingPolicy(4, 0u);
}

DirectSamplingPolicy veiledReceiverDirectSampling(bool eligible, uint phase) {
    return eligible ? DirectSamplingPolicy(DIRECT_LIGHT_SAMPLES, phase & 3u) : veiledReferenceDirectSampling();
}

int veiledDirectTerrainSampleCount(DirectSamplingPolicy policy) {
    int count = policy.terrainSamples;
    return count == 1 || count == 2 ? count : 4;
}

int veiledDirectQuadraturePoint(DirectSamplingPolicy policy, uvec4 emitterKey, int ordinal) {
    if (veiledDirectTerrainSampleCount(policy) == 4) return ordinal;
    uint rotation = emitterKey.x ^ emitterKey.y ^ emitterKey.z ^ emitterKey.w;
    return int((policy.phase + rotation + uint(ordinal)) & 3u);
}

#endif
