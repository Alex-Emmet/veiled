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

#if VEILED_RENDER_DEBUG == 29
uniform bool veiledOpticalAnimatedAtlas;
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
    bool matches = publishedDirectSceneMatches(frameCounter);
    uint dependencies = 0u;
    uint repair = 0u;
    if (matches) {
        dependencies = (readDirectStatus(directPublishedCelestial) != 0u ? 8u : 0u)
            | (readDirectStatus(directIntervalPublished) != 0u ? 16u : 0u)
            | ((readDirectStatus(directFlags) & directUnsupportedTopology) != 0u ? 32u : 0u)
            | (readDirectStatus(directCutoutDependency) != 0u ? 64u : 0u)
            | (veiledOpticalAnimatedAtlas ? 128u : 0u);
        if (readDirectStatus(directRepairFrame) == uint(frameCounter)) {
            float widening = uintBitsToFloat(readDirectStatus(directLowerInflation))
                + uintBitsToFloat(readDirectStatus(directUpperInflation));
            repair = widening >= 0.0 && !isinf(widening)
                ? secondaryDebugMagnitude(widening * 0.5) : secondaryDebugInvalid;
        }
    }
    return vec3(veiledSecondaryDebugBound, repair, dependencies | veiledSecondaryDebugAge) / 255.0;
}
#endif

SecondarySample sampleSecondaryRadiance(vec3 receiver) {
    SecondarySample incomplete = SecondarySample(vec3(0.0), false, 0.0);
#if VEILED_RENDER_DEBUG == 29
    veiledSecondaryDebugAge = 0u;
    veiledSecondaryDebugBound = secondaryDebugMismatch;
    if (!publishedDirectSceneMatches(frameCounter) || !currentSecondarySeedsMatch()) return incomplete;
    veiledSecondaryDebugBound = secondaryDebugRejected;
#endif
    if (!currentSecondarySolveIsPublished()) return incomplete;
    vec3 query = lpvPosition(receiver);
    vec3 position = query - 0.5;
    ivec3 first = ivec3(floor(position));
    ivec3 containing = ivec3(floor(query)) - first;
#if VEILED_RENDER_DEBUG == 29
    ivec3 receiverCell = first + containing;
    veiledSecondaryDebugBound = secondaryCellInSolveDomain(receiverCell) && opticalCellKnown(receiverCell)
        ? secondaryDebugUnsupported : secondaryDebugMissing;
#endif
    int origin = containing.x + 2 * containing.y + 4 * containing.z;

    uint words[8];
    bool exact[8];
    for (int i = 0; i < 8; ++i) {
        ivec3 cell = first + lpvCornerOffset(i);
        bool known = secondaryCellInSolveDomain(cell) && opticalCellKnown(cell);
        uint material = known ? opticalMaterial(cell) : 0u;
        exact[i] = known && materialTransportKind(material) == OPTICAL_TRANSPORT_EXACT;
        words[i] = exact[i] ? material : 0u;
    }
    if (!exact[origin] || materialFaces(words[origin]) == 63u) return incomplete;

    vec3 fraction = fract(position);
    float visibility[8];
    lpvCornerVisibility(words, origin, fraction, false, visibility);
    // Unknown cells are treated as open when proving that no supported route can reach them.
    for (int i = 0; i < 8; ++i) {
        if (!exact[i] && visibility[i] > 0.0) return incomplete;
    }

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
#if VEILED_RENDER_DEBUG != 29
        if (age == 0u) return incomplete;
#endif
        maturity = min(maturity, age);
        vec4 field = texelFetch(veiledSecondaryATex, first + corner, 0);
        sum += field.rgb * weight;
        radius += field.a * weight;
        largest = max(largest, max(field.r, max(field.g, field.b)));
        weights += weight;
    }
#if VEILED_RENDER_DEBUG == 29
    veiledSecondaryDebugBound = secondaryDebugInvalid;
#endif
    if (weights <= 0.0 || any(isnan(sum)) || any(isinf(sum))) return incomplete;
    float error = intervals ? radius / weights
        : uintBitsToFloat(readDirectStatus(directResidualMaximum)) / (1.0 - secondaryContractionUpper);
    // The bound covers FP32 accumulation and normalization of the eight positive taps.
    error += (largest + error) * 0.000002;
#if VEILED_RENDER_DEBUG == 29
    if (error >= 0.0 && !isinf(error)) veiledSecondaryDebugBound = secondaryDebugMagnitude(error);
    if (maturity == 0u) return incomplete;
#endif
    if (error > secondaryRadianceBudget || isnan(error) || isinf(error)) return incomplete;
#if VEILED_RENDER_DEBUG == 29
    veiledSecondaryDebugAge = min(maturity, 7u);
#endif
    float enable = clamp((float(maturity) - float(directReadyFrames)) / 4.0, 0.0, 1.0);
    return SecondarySample(sum / weights, true, enable);
}

vec3 resolveSecondaryBlockLight(vec3 receiver, DirectLightReceiver surface, vec3 fallback, bool primaryReceiver, out vec3 specular,
        out float replacementWeight, out vec3 indirect) {
    specular = vec3(0.0);
    replacementWeight = 0.0;
    indirect = vec3(0.0);
    float coverage = smoothstep(directFadeStart, directFadeEnd, directCoverageMargin(receiver));
    bool actorShadowHistoryEligible = false;
    if (!publishedDirectSceneMatches(frameCounter)) {
#ifdef VEILED_ACTOR_BLOCKERS
        if (coverage > 0.0) veiledActorShadowReactive = true;
#endif
        veiledDirectReceiverFlags = directGenerationMismatch;
        return fallback;
    }
    if (coverage <= 0.0) {
        veiledDirectReceiverFlags = directMissingBaseline;
        return fallback;
    }

#ifdef VEILED_ACTOR_BLOCKERS
    actorShadowHistoryEligible = primaryReceiver && veiledActorShadowHistoryStable
        && readDirectStatus(directCutoutDependency) == 0u;
    // A changed source or blocker can remove the last actor query on this receiver.
    if (primaryReceiver && !actorShadowHistoryEligible) veiledActorShadowReactive = true;
#endif
    DirectLightingResult direct = evaluateDirectLighting(receiver, surface, actorShadowHistoryEligible);
    veiledDirectReceiverFlags = direct.flags;
    if (direct.flags != 0u) {
#ifdef VEILED_ACTOR_BLOCKERS
        veiledActorShadowReactive = true;
#endif
        return fallback;
    }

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
