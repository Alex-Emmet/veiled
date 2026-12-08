#ifndef VEILED_LPV_SECONDARY_SAMPLE_GLSL
#define VEILED_LPV_SECONDARY_SAMPLE_GLSL

#include "/lib/lpv/secondary_domain.glsl"
#include "/lib/lpv/secondary_certificate.glsl"
#include "/lib/lpv/sample.glsl"

uniform sampler3D veiledSecondaryATex;
struct SecondarySample {
    vec3 radiance;
    bool complete;
    // False when uncertified taps were omitted; the radiance is then a lower bound, not the certified estimate.
    bool exact;
    bool stable;
};

#if VEILED_RENDER_DEBUG == 29
const uint secondaryDebugInvalid = 250u;
const uint secondaryDebugUnsupported = 251u;
const uint secondaryDebugMissing = 252u;
const uint secondaryDebugRejected = 253u;
const uint secondaryDebugMismatch = 254u;
const uint secondaryDebugNoReceiver = 255u;
uint veiledSecondaryDebugBound = secondaryDebugNoReceiver;
uint veiledSecondaryDebugAge = 0u;

uint secondaryDebugMagnitude(float radius) {
    // Eight steps per doubling relative to the radiance error budget.
    return uint(min(249.0, ceil(8.0 * log2(1.0 + radius / secondaryRadianceBudget))));
}

vec3 secondaryCertificationDebugColor() {
    bool matches = currentSecondaryDescriptorValid();
    uint dependencies = 0u;
    uint repair = 0u;
    if (matches) {
        dependencies = (currentSecondary(directPublishedCelestial) != 0u ? 8u : 0u)
            | (currentSecondary(directIntervalPublished) != 0u ? 16u : 0u)
            | ((currentSecondary(directFlags) & directUnsupportedTopology) != 0u ? 32u : 0u)
            | (readDirectStatus(directCutoutDependency) != 0u ? 64u : 0u)
            | (veiledOpticalAnimatedAtlas ? 128u : 0u);
        if (readSecondaryWork(directRepairFrame) == uint(frameCounter)) {
            float widening = uintBitsToFloat(readSecondaryWork(directLowerInflation))
                + uintBitsToFloat(readSecondaryWork(directUpperInflation));
            repair = widening >= 0.0 && !isinf(widening)
                ? secondaryDebugMagnitude(widening * 0.5) : secondaryDebugInvalid;
        }
    }
    return vec3(veiledSecondaryDebugBound, repair, dependencies | veiledSecondaryDebugAge) / 255.0;
}
#endif

SecondarySample sampleSecondaryRadiance(vec3 receiver) {
    SecondarySample incomplete = SecondarySample(vec3(0.0), false, false, false);
#if VEILED_RENDER_DEBUG == 29
    veiledSecondaryDebugAge = 0u;
    veiledSecondaryDebugBound = secondaryDebugMismatch;
    if (!currentSecondaryDescriptorValid()) return incomplete;
    veiledSecondaryDebugBound = secondaryDebugRejected;
#endif
    if (!currentSecondarySolveIsPublished()) return incomplete;
    vec3 query = lpvPosition(receiver);
    vec3 position = query - 0.5;
    ivec3 first = ivec3(floor(position));
    ivec4 bounds = secondaryDomainBounds();
    ivec3 containing = ivec3(floor(query)) - first;
    int origin = containing.x + 2 * containing.y + 4 * containing.z;

#if VEILED_RENDER_DEBUG == 29
    veiledSecondaryDebugBound = secondaryDebugMissing;
#endif
    uint words[8];
    for (int i = 0; i < 8; ++i) {
        ivec3 cell = first + lpvCornerOffset(i);
        if (!opticalCellKnown(cell)) return incomplete;
        words[i] = opticalMaterial(cell);
        if (materialTransportKind(words[i]) != OPTICAL_TRANSPORT_EXACT) {
#if VEILED_RENDER_DEBUG == 29
            veiledSecondaryDebugBound = secondaryDebugUnsupported;
#endif
            return incomplete;
        }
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
    bool intervals = currentSecondary(directIntervalPublished) != 0u;
#if VEILED_RENDER_DEBUG == 29
    float debugRadius = 0.0;
    float debugLargest = 0.0;
    uint debugAge = 7u;
#endif
    for (int i = 0; i < 8; ++i) {
        ivec3 corner = lpvCornerOffset(i);
        vec3 trilinear = mix(1.0 - fraction, fraction, vec3(corner));
        float weight = trilinear.x * trilinear.y * trilinear.z * visibility[i];
        if (weight <= 0.0) continue;

        // Radiance is nonnegative, so an uncertified corner contributes zero and the sample stays a lower bound.
        weights += weight;
        uint age = secondaryCellInSolveDomain(first + corner, bounds) ? secondaryCellMaturity(first + corner) : 0u;
#if VEILED_RENDER_DEBUG == 29
        vec4 diagnostic = texelFetch(veiledSecondaryATex, first + corner, 0);
        debugRadius += diagnostic.a * weight;
        debugLargest = max(debugLargest, max(diagnostic.r, max(diagnostic.g, diagnostic.b)));
        debugAge = min(debugAge, age);
#endif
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
#if VEILED_RENDER_DEBUG == 29
    float debugError = intervals ? debugRadius / weights
        : uintBitsToFloat(currentSecondary(directResidualMaximum)) / (1.0 - secondaryContractionUpper);
    debugError += (debugLargest + debugError) * 0.000002;
    veiledSecondaryDebugBound = debugError >= 0.0 && !isinf(debugError)
        ? secondaryDebugMagnitude(debugError) : secondaryDebugInvalid;
    veiledSecondaryDebugAge = debugAge;
#endif
    if (!certified || any(isnan(sum)) || any(isinf(sum))) return incomplete;
    float error = intervals ? radius / weights : (fadedWeights / weights)
        * (uintBitsToFloat(currentSecondary(directResidualMaximum)) / (1.0 - secondaryContractionUpper));
    // The bound covers FP32 accumulation and normalization of the eight positive taps.
    error += (largest + error) * 0.000002;
    if (error > secondaryRadianceBudget || isnan(error) || isinf(error)) return incomplete;
    // Weight sums can round equal even when a tiny tap was skipped, so exactness tracks skips directly.
    bool exact = !skipped;
    // A partial sample subtracts the retained taps' error so it stays below the solved field.
    vec3 radiance = exact ? sum / weights : max(sum / weights - error, vec3(0.0));
    return SecondarySample(radiance, true, exact, exact && !fading);
}

#endif
