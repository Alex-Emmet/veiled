#ifndef VEILED_LPV_SECONDARY_DOMAIN_GLSL
#define VEILED_LPV_SECONDARY_DOMAIN_GLSL

#include "/lib/lpv/coordinates.glsl"
#include "/lib/lpv/cutout_data.glsl"
#include "/lib/shadow/coverage.glsl"
#include "/lib/skylight.glsl"
#include "/lib/options.glsl"
#ifdef DIRECTIONAL_LIGHTING
#include "/lib/lighting/celestial_direct.glsl"
#endif

const float directMaxEmitterRange = opticalMaxEmitterRange;
const float directCaptureHalo = float(VEILED_LPV_DIRECT_SUPPORT_HALO);
const int secondarySolveHalo = int(VEILED_LPV_SECONDARY_SOLVE_HALO);
const float secondaryRetention = 0.85;
const float secondaryContractionUpper = 0.851;
const float secondaryRadianceBudget = 0.0002;
// Rounded down from a radiance error budget of 0.0002 times (1 - contractionUpper).
const float secondaryResidualLimit = 0.00002979;
const float secondaryMinNormal = 1.1754943508222875e-38;
uniform bool veiledCasterIndependentTerrain;

vec3 secondaryStoredValue(vec3 value) {
    return mix(value, vec3(0.0), lessThan(abs(value), vec3(secondaryMinNormal)));
}

float directCoverageMargin(vec3 receiver) {
    vec3 position = lpvPosition(receiver);
    vec3 edge = min(position, vec3(lpvSize) - position);
    float cellMargin = min(min(edge.x, edge.y), edge.z);
    if (!veiledCasterIndependentTerrain || readDirectStatus(directCutoutDependency) != 0u) {
        float terrainMargin = shadowCasterDistance() - max(abs(receiver.x), abs(receiver.z));
        cellMargin = min(cellMargin, terrainMargin);
    }
    return cellMargin - directCaptureHalo;
}

ivec4 secondaryDomainBounds() {
    vec2 center = cameraPositionFract.xz + float(LPV_SIZE / 2) - 0.5;
    float radius = shadowCasterDistance() - float(secondarySolveHalo) - 0.5;
    ivec2 first = ivec2(clamp(ceil(center - radius), 0.0, float(LPV_SIZE)));
    ivec2 last = ivec2(clamp(floor(center + radius), -1.0, float(LPV_SIZE - 1)));
    return ivec4(first, last);
}

uint secondaryDomainStamp() {
    uvec4 bounds = uvec4(secondaryDomainBounds() + 1);
    return bounds.x | (bounds.y << 8u) | (bounds.z << 16u) | (bounds.w << 24u);
}

bool secondaryCellInSolveDomain(ivec3 cell, ivec4 bounds) {
    if (any(lessThan(cell, ivec3(secondarySolveHalo)))
            || any(greaterThanEqual(cell, lpvSize - secondarySolveHalo))) return false;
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

// True when patch seeds receive a celestial term that changes with time, weather and shadow casters.
bool secondaryCelestialActive() {
#ifdef DIRECTIONAL_LIGHTING
    return veiledCelestialDirectBound() > 0.0;
#else
    return false;
#endif
}

// The count covers admitted sources and bounded uncertain sources at maximum catalogue power.
float secondarySeedBound() {
    vec3 sky = skyIrradiance();
    float celestial = 0.0;
#ifdef DIRECTIONAL_LIGHTING
    celestial = veiledCelestialDirectBound();
#endif
    return ceil(float(readDirectStatus(directPossibleEmitterCount)) * opticalEmitterMaximum
        + max(sky.r, max(sky.g, sky.b)) + celestial);
}

float secondaryFieldBound() {
    // The denominator rounds the minimum available margin down.
    return ceil(secondarySeedBound() / 0.14899);
}

#endif
