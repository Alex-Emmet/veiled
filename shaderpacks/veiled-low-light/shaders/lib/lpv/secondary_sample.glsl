#ifndef VEILED_LPV_SECONDARY_SAMPLE_GLSL
#define VEILED_LPV_SECONDARY_SAMPLE_GLSL

#include "/lib/lpv/block_shadow.glsl"
#include "/lib/lpv/secondary_domain.glsl"

uniform sampler3D veiledSecondaryATex;
uint veiledDirectReceiverFlags = 0u;
#if VEILED_RENDER_DEBUG == 23
vec3 veiledDirectDebugIrradiance = vec3(0.0);
#endif
#if VEILED_RENDER_DEBUG == 24
vec3 veiledSecondaryDebugRadiance = vec3(0.0);
#endif

struct SecondarySample {
    vec3 radiance;
    bool complete;
};

SecondarySample sampleSecondaryRadiance(vec3 receiver) {
    SecondarySample incomplete = SecondarySample(vec3(0.0), false);
    vec3 query = lpvPosition(receiver);
    vec3 position = query - 0.5;
    ivec3 first = ivec3(floor(position));
    ivec3 containing = ivec3(floor(query)) - first;
    int origin = containing.x + 2 * containing.y + 4 * containing.z;

    uint words[8];
    for (int i = 0; i < 8; ++i) {
        ivec3 cell = first + lpvCornerOffset(i);
        if (!secondaryCellInSolveDomain(cell) || !opticalCellKnown(cell)) return incomplete;
        words[i] = opticalMaterial(cell);
    }
    if (materialFaces(words[origin]) == 63u) return incomplete;

    vec3 fraction = fract(position);
    float visibility[8];
    lpvCornerVisibility(words, origin, fraction, false, visibility);
    vec3 sum = vec3(0.0);
    float weights = 0.0;
    for (int i = 0; i < 8; ++i) {
        ivec3 corner = lpvCornerOffset(i);
        vec3 trilinear = mix(1.0 - fraction, fraction, vec3(corner));
        float weight = trilinear.x * trilinear.y * trilinear.z * visibility[i];
        if (weight <= 0.0) continue;

        sum += texelFetch(veiledSecondaryATex, first + corner, 0).rgb * weight;
        weights += weight;
    }
    if (weights <= 0.0 || any(isnan(sum)) || any(isinf(sum))) return incomplete;
    return SecondarySample(sum / weights, true);
}

vec3 resolveSecondaryBlockLight(vec3 receiver, vec3 normal, vec3 fallback) {
    if (!publishedDirectSceneMatches(frameCounter)) {
        veiledDirectReceiverFlags = directGenerationMismatch;
        return fallback;
    }
    float coverage = smoothstep(1.0, 4.0, directCoverageMargin(receiver));
    if (coverage <= 0.0) {
        veiledDirectReceiverFlags = directMissingBaseline;
        return fallback;
    }

    DirectResult direct = evaluateDirectIrradiance(receiver, normal);
    veiledDirectReceiverFlags = direct.flags;
    if (!direct.complete) return fallback;

    vec3 irradiance = direct.irradiance;
#if VEILED_RENDER_DEBUG == 23
    veiledDirectDebugIrradiance = irradiance;
#endif
    if (currentSecondarySolveIsComplete()) {
        SecondarySample secondary = sampleSecondaryRadiance(receiver);
        float enable = float(readDirectStatus(directStreak) - directReadyFrames) / 4.0;
        if (secondary.complete) {
            irradiance += (3.141592653589793 * enable) * secondary.radiance;
#if VEILED_RENDER_DEBUG == 24
            veiledSecondaryDebugRadiance = secondary.radiance;
#endif
        }
    }
    return mix(fallback, irradiance, coverage);
}

#endif
