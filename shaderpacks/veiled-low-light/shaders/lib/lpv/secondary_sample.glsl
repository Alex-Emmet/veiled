#ifndef VEILED_LPV_SECONDARY_SAMPLE_GLSL
#define VEILED_LPV_SECONDARY_SAMPLE_GLSL

#include "/lib/lpv/block_shadow.glsl"
#include "/lib/lpv/secondary_domain.glsl"
#include "/lib/lpv/secondary_certificate.glsl"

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
    float maturity;
};

SecondarySample sampleSecondaryRadiance(vec3 receiver) {
    SecondarySample incomplete = SecondarySample(vec3(0.0), false, 0.0);
    if (!currentSecondarySolveIsPublished()) return incomplete;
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
        if (materialTransportKind(words[i]) != OPTICAL_TRANSPORT_EXACT) return incomplete;
    }
    if (materialFaces(words[origin]) == 63u) return incomplete;

    vec3 fraction = fract(position);
    float visibility[8];
    lpvCornerVisibility(words, origin, fraction, false, visibility);
    vec3 sum = vec3(0.0);
    float weights = 0.0;
    float radius = 0.0;
    float largest = 0.0;
    bool intervals = readDirectStatus(directIntervalPublished) != 0u;
    uint maturity = directReadyFrames + 4u;
    for (int i = 0; i < 8; ++i) {
        ivec3 corner = lpvCornerOffset(i);
        vec3 trilinear = mix(1.0 - fraction, fraction, vec3(corner));
        float weight = trilinear.x * trilinear.y * trilinear.z * visibility[i];
        if (weight <= 0.0) continue;

        uint age = secondaryCellMaturity(first + corner);
        if (age == 0u) return incomplete;
        maturity = min(maturity, age);
        vec4 field = texelFetch(veiledSecondaryATex, first + corner, 0);
        sum += field.rgb * weight;
        radius += field.a * weight;
        largest = max(largest, max(field.r, max(field.g, field.b)));
        weights += weight;
    }
    if (weights <= 0.0 || any(isnan(sum)) || any(isinf(sum))) return incomplete;
    float error = intervals ? radius / weights
        : uintBitsToFloat(readDirectStatus(directResidualMaximum)) / (1.0 - secondaryContractionUpper);
    // The bound covers FP32 accumulation and normalization of the eight positive taps.
    error += (largest + error) * 0.000002;
    if (error > secondaryRadianceBudget || isnan(error) || isinf(error)) return incomplete;
    float enable = clamp((float(maturity) - float(directReadyFrames)) / 4.0, 0.0, 1.0);
    return SecondarySample(sum / weights, true, enable);
}

vec3 resolveSecondaryBlockLight(vec3 receiver, DirectLightReceiver surface, vec3 fallback, out vec3 specular,
        out float replacementWeight, out vec3 indirect) {
    specular = vec3(0.0);
    replacementWeight = 0.0;
    indirect = vec3(0.0);
    if (!publishedDirectSceneMatches(frameCounter)) {
        veiledDirectReceiverFlags = directGenerationMismatch;
        return fallback;
    }
    float coverage = smoothstep(directFadeStart, directFadeEnd, directCoverageMargin(receiver));
    if (coverage <= 0.0) {
        veiledDirectReceiverFlags = directMissingBaseline;
        return fallback;
    }

    DirectLightingResult direct = evaluateDirectLighting(receiver, surface);
    veiledDirectReceiverFlags = direct.flags;
    if (direct.flags != 0u) return fallback;

    replacementWeight = coverage;
    specular = direct.specularRadiance * coverage;
    vec3 irradiance = direct.irradiance / veiledPi;
#if VEILED_RENDER_DEBUG == 23
    veiledDirectDebugIrradiance = irradiance;
#endif
    SecondarySample secondary = sampleSecondaryRadiance(receiver);
    if (secondary.complete) {
        vec3 ambient = secondary.maturity * secondary.radiance;
        irradiance += ambient;
        indirect = ambient * coverage;
#if VEILED_RENDER_DEBUG == 24
        veiledSecondaryDebugRadiance = secondary.radiance;
#endif
    }
    return mix(fallback, irradiance, coverage);
}

#endif
