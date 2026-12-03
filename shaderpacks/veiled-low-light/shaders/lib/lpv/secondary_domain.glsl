#ifndef VEILED_LPV_SECONDARY_DOMAIN_GLSL
#define VEILED_LPV_SECONDARY_DOMAIN_GLSL

#include "/lib/lpv/coordinates.glsl"
#include "/lib/lpv/cutout_data.glsl"
#include "/lib/shadow/coverage.glsl"
#include "/lib/skylight.glsl"

const float directRadius = opticalEmitterRange;
const float directGuard = ceil(directRadius + cutoutOverhang + lightReceiverOffset);
const float secondaryRetention = 0.85;
const float secondaryContractionUpper = 0.851;
const float secondaryRadianceBudget = 0.0002;
// Rounded down from a radiance error budget of 0.0002 times (1 - contractionUpper).
const float secondaryResidualLimit = 0.00002979;
const float secondaryMinNormal = 1.1754943508222875e-38;

vec3 secondaryStoredValue(vec3 value) {
    return mix(value, vec3(0.0), lessThan(abs(value), vec3(secondaryMinNormal)));
}

float directCoverageMargin(vec3 receiver) {
    vec3 position = lpvPosition(receiver);
    vec3 edge = min(position, vec3(lpvSize) - position);
    float cellMargin = min(min(edge.x, edge.y), edge.z);
    float terrainMargin = shadowCasterDistance() - max(abs(receiver.x), abs(receiver.z));
    return min(cellMargin, terrainMargin) - directGuard;
}

ivec4 secondaryDomainBounds() {
    vec2 center = cameraPositionFract.xz + float(LPV_SIZE / 2) - 0.5;
    float radius = shadowCasterDistance() - directGuard - 0.5;
    ivec2 first = ivec2(clamp(ceil(center - radius), 0.0, float(LPV_SIZE)));
    ivec2 last = ivec2(clamp(floor(center + radius), -1.0, float(LPV_SIZE - 1)));
    return ivec4(first, last);
}

uint secondaryDomainStamp() {
    uvec4 bounds = uvec4(secondaryDomainBounds() + 1);
    return bounds.x | (bounds.y << 8u) | (bounds.z << 16u) | (bounds.w << 24u);
}

bool secondaryCellInSolveDomain(ivec3 cell, ivec4 bounds) {
    int guard = int(directGuard);
    if (any(lessThan(cell, ivec3(guard))) || any(greaterThanEqual(cell, lpvSize - guard))) return false;
    return all(greaterThanEqual(cell.xz, bounds.xy)) && all(lessThanEqual(cell.xz, bounds.zw));
}

bool secondaryCellInSolveDomain(ivec3 cell) {
    return secondaryCellInSolveDomain(cell, secondaryDomainBounds());
}

bool secondaryUsesIntervals() {
    const uint localUncertainty = directMissingBaseline | directUnsupportedTopology | directIncompleteRay | directWorkExhausted;
    uint flags = readDirectStatus(directFlags);
    return (flags & localUncertainty) != 0u && (flags & ~localUncertainty) == 0u
        && readDirectStatus(directSourceFlags) == 0u && opticalBaselineDescriptorMatches();
}

// The bound includes every registered source at its maximum plus unattenuated sky.
float secondarySeedBound() {
    vec3 sky = skyIrradiance();
    return ceil(float(readDirectStatus(directEmitterCount)) * opticalEmitterMaximum + max(sky.r, max(sky.g, sky.b)));
}

float secondaryFieldBound() {
    // The denominator rounds the minimum available margin down.
    return ceil(secondarySeedBound() / 0.14899);
}

#endif
