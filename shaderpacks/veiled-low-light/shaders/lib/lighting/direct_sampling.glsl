#ifndef VEILED_DIRECT_SAMPLING_GLSL
#define VEILED_DIRECT_SAMPLING_GLSL

#include "/lib/options.glsl"

struct DirectSamplingPolicy {
    int terrainSamples;
    uint phase;
    // Zero keeps the fixed quadrature; other values carry the pixel and jitter samples inside each emitter stratum.
    uint seed;
};

uint veiledDirectHash(uint value) {
    value ^= value >> 16u;
    value *= 0x7feb352du;
    value ^= value >> 15u;
    value *= 0x846ca68bu;
    return value ^ (value >> 16u);
}

DirectSamplingPolicy veiledReferenceDirectSampling() {
    return DirectSamplingPolicy(4, 0u, 0u);
}

// Jittered policies follow a screen-space pattern that temporal resolve can average.
uint veiledDirectPixelSeed(ivec2 pixel) {
#ifdef VEILED_TAA_ACTIVE
    return 1u | (uint(pixel.x & 32767) << 1u) | (uint(pixel.y & 32767) << 16u);
#else
    return 0u;
#endif
}

vec2 veiledDirectSeedPixel(uint seed) {
    return vec2(uvec2(seed >> 1u, seed >> 16u) & 32767u);
}

float veiledDirectGradientNoise(vec2 pixel) {
    return fract(52.9829189 * fract(dot(pixel + 5.588238 * float(frameCounter & 63), vec2(0.06711056, 0.00583715))));
}

DirectSamplingPolicy veiledPixelDirectSampling(ivec2 pixel) {
    return DirectSamplingPolicy(4, 0u, veiledDirectPixelSeed(pixel));
}

DirectSamplingPolicy veiledReceiverDirectSampling(bool eligible, uint phase, ivec2 pixel) {
    return DirectSamplingPolicy(eligible ? DIRECT_LIGHT_SAMPLES : 4, eligible ? phase & 3u : 0u, veiledDirectPixelSeed(pixel));
}

int veiledDirectTerrainSampleCount(DirectSamplingPolicy policy) {
    int count = policy.terrainSamples;
    return count == 1 || count == 2 ? count : 4;
}

// Jittered estimates converge over frames, so distant or crowded receivers trace fewer rays per emitter.
int veiledDirectEmitterSampleCount(DirectSamplingPolicy policy, float cameraDistance, int sources) {
    int count = veiledDirectTerrainSampleCount(policy);
    if (policy.seed == 0u) return count;
    int distanceLimit = cameraDistance < 12.0 ? 4 : cameraDistance < 20.0 ? 2 : 1;
    int loadLimit = sources <= 3 ? 4 : sources <= 8 ? 2 : 1;
    return min(count, min(distanceLimit, loadLimit));
}

uint veiledDirectEmitterHash(uvec4 emitterKey) {
    return veiledDirectHash(emitterKey.x ^ veiledDirectHash(emitterKey.y
        ^ veiledDirectHash(emitterKey.z ^ veiledDirectHash(emitterKey.w))));
}

int veiledDirectQuadraturePoint(DirectSamplingPolicy policy, uvec4 emitterKey, int ordinal, int count) {
    if (policy.seed != 0u) {
        // Neighbouring pixels take different strata, and each pixel cycles through all four over frames.
        uvec2 pixel = uvec2(veiledDirectSeedPixel(policy.seed));
        uint rotation = veiledDirectEmitterHash(emitterKey) + uint(frameCounter) + pixel.x + 2u * pixel.y;
        return int((rotation + uint(ordinal * 4 / count)) & 3u);
    }
    if (count == 4) return ordinal;
    uint rotation = emitterKey.x ^ emitterKey.y ^ emitterKey.z ^ emitterKey.w;
    return int((policy.phase + rotation + uint(ordinal)) & 3u);
}

vec3 veiledDirectStratumOffset(DirectSamplingPolicy policy, uvec4 emitterKey, int ordinal) {
    vec2 pixel = veiledDirectSeedPixel(policy.seed);
    uint bits = veiledDirectHash(veiledDirectEmitterHash(emitterKey) + uint(ordinal) * 0x9e3779b9u);
    vec3 shift = vec3(uvec3(bits, bits >> 10u, bits >> 20u) & 1023u) / 1024.0;
    return fract(vec3(veiledDirectGradientNoise(pixel), veiledDirectGradientNoise(pixel + vec2(47.0, 17.0)),
        veiledDirectGradientNoise(pixel + vec2(13.0, 71.0))) + shift);
}

#endif
