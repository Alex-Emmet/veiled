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
    // False when uncertified taps were omitted; the radiance is then a lower bound, not the certified estimate.
    bool exact;
    bool stable;
};
bool veiledSecondaryUnstable = false;

SecondarySample sampleSecondaryRadiance(vec3 receiver) {
    SecondarySample incomplete = SecondarySample(vec3(0.0), false, false, false);
    if (!currentSecondarySolveIsPublished()) return incomplete;
    vec3 query = lpvPosition(receiver);
    vec3 position = query - 0.5;
    ivec3 first = ivec3(floor(position));
    ivec4 bounds = secondaryDomainBounds();
    ivec3 containing = ivec3(floor(query)) - first;
    int origin = containing.x + 2 * containing.y + 4 * containing.z;

    uint words[8];
    for (int i = 0; i < 8; ++i) {
        ivec3 cell = first + lpvCornerOffset(i);
        if (!opticalCellKnown(cell)) return incomplete;
        words[i] = opticalMaterial(cell);
        if (materialTransportKind(words[i]) != OPTICAL_TRANSPORT_EXACT) return incomplete;
    }
    if (materialFaces(words[origin]) == 63u) return incomplete;

    vec3 fraction = fract(position);
    float visibility[8];
    lpvCornerVisibility(words, origin, fraction, false, visibility);
    vec3 sum = vec3(0.0);
    float weights = 0.0;
    float fadedWeights = 0.0;
    bool certified = false;
    bool skipped = false;
    bool fading = false;
    float radius = 0.0;
    float largest = 0.0;
    bool intervals = readDirectStatus(directIntervalPublished) != 0u;
    for (int i = 0; i < 8; ++i) {
        ivec3 corner = lpvCornerOffset(i);
        vec3 trilinear = mix(1.0 - fraction, fraction, vec3(corner));
        float weight = trilinear.x * trilinear.y * trilinear.z * visibility[i];
        if (weight <= 0.0) continue;

        // Radiance is nonnegative, so an uncertified corner contributes zero and the sample stays a lower bound.
        weights += weight;
        uint age = secondaryCellInSolveDomain(first + corner, bounds) ? secondaryCellMaturity(first + corner) : 0u;
        if (age == 0u) {
            skipped = true;
            continue;
        }
        // Each tap fades in with its own maturity, so a newly certified tap cannot darken mature neighbours.
        float fade = clamp((float(age) - float(directReadyFrames)) / 4.0, 0.0, 1.0);
        vec4 field = texelFetch(veiledSecondaryATex, first + corner, 0);
        float fadedWeight = weight * fade;
        sum += field.rgb * fadedWeight;
        radius += field.a * fadedWeight;
        largest = max(largest, fade * max(field.r, max(field.g, field.b)));
        fadedWeights += fadedWeight;
        certified = true;
        fading = fading || age < directReadyFrames + 4u;
    }
    if (!certified || any(isnan(sum)) || any(isinf(sum))) return incomplete;
    float error = intervals ? radius / weights : (fadedWeights / weights)
        * (uintBitsToFloat(readDirectStatus(directResidualMaximum)) / (1.0 - secondaryContractionUpper));
    // The bound covers FP32 accumulation and normalization of the eight positive taps.
    error += (largest + error) * 0.000002;
    if (error > secondaryRadianceBudget || isnan(error) || isinf(error)) return incomplete;
    // Weight sums can round equal even when a tiny tap was skipped, so exactness tracks skips directly.
    bool exact = !skipped;
    // A partial sample subtracts the retained taps' error so it stays below the solved field.
    vec3 radiance = exact ? sum / weights : max(sum / weights - error, vec3(0.0));
    return SecondarySample(radiance, true, exact, exact && !fading);
}

vec3 resolveSecondaryBlockLight(vec3 receiver, DirectLightReceiver surface, vec3 fallback, bool allowBoundedDiffuse, out vec3 specular,
        out float replacementWeight, out vec3 indirect) {
    veiledActorShadowFlags = 0u;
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
    const bool reference = LPV_SIZE == VEILED_LPV_REFERENCE_SIZE;
    if (reference) veiledDirectReceiverFlags |= veiledActorShadowFlags;
    vec3 boundedIrradiance = vec3(0.0);
    bool bounded = !reference && direct.flags != 0u && allowBoundedDiffuse && surface.material.kind == 0
        && veiledBoundedDiffuse(direct, boundedIrradiance);
    if (direct.flags != 0u && !bounded) return fallback;
#if VEILED_RENDER_DEBUG == 26
    veiledDirectReceiverFlags = bounded ? VEILED_DIRECT_DIFFUSE_BOUNDED_FLAG : veiledDirectReceiverFlags | veiledActorShadowFlags;
#endif

    replacementWeight = coverage;
    if (!bounded) specular = (direct.specularRadiance + direct.actorFallbackSpecular) * coverage;
    vec3 irradiance = (bounded ? boundedIrradiance : direct.irradiance + direct.actorFallbackIrradiance) / veiledPi;
#if VEILED_RENDER_DEBUG == 23
    veiledDirectDebugIrradiance = irradiance;
#endif
    SecondarySample secondary = sampleSecondaryRadiance(receiver);
    veiledSecondaryUnstable = secondary.complete && !secondary.stable;
    if (secondary.complete) {
        vec3 ambient = secondary.radiance;
        irradiance += ambient;
        indirect = ambient * coverage;
#if VEILED_RENDER_DEBUG == 24
        veiledSecondaryDebugRadiance = secondary.radiance;
#endif
    }
    return mix(fallback, irradiance, coverage);
}

#endif
