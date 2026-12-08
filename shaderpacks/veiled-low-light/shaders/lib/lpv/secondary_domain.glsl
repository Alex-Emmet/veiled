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

const float directRadius = opticalEmitterRange;
const float secondaryRetention = 0.85;
const float secondaryContractionUpper = VEILED_SECONDARY_CONTRACTION_UPPER;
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

#ifdef DIRECT_STATUS_PUBLISH
void stampSecondarySeeds() {
    writeDirectStatus(directSeedAbi, uint(veiledRendererAbi));
    writeDirectStatus(directSeedWorldLow, uint(veiledRenderEpoch.x));
    writeDirectStatus(directSeedWorldHigh, uint(veiledRenderEpoch.y));
    writeDirectStatus(directSeedMaterial, lpvMaterialStamp());
    writeDirectStatus(directSeedScene, uint(veiledOpticalHistoryGeneration));
    writeDirectStatus(directSeedOriginX, uint(cameraPositionInt.x));
    writeDirectStatus(directSeedOriginY, uint(cameraPositionInt.y));
    writeDirectStatus(directSeedOriginZ, uint(cameraPositionInt.z));
    writeDirectStatus(directSeedDomain, secondaryDomainStamp());
    writeDirectStatus(directSeedFrame, uint(frameCounter));
}
#endif

bool currentSecondarySeedsMatch() {
    return frameCounter >= 0 && opticalBaselineDescriptorMatches()
        && readDirectStatus(directSeedFrame) == uint(frameCounter)
        && readDirectStatus(directSeedAbi) == uint(veiledRendererAbi)
        && readDirectStatus(directSeedWorldLow) == uint(veiledRenderEpoch.x)
        && readDirectStatus(directSeedWorldHigh) == uint(veiledRenderEpoch.y)
        && readDirectStatus(directSeedMaterial) == lpvMaterialStamp()
        && readDirectStatus(directSeedScene) == uint(veiledOpticalHistoryGeneration)
        && readDirectStatus(directSeedOriginX) == uint(cameraPositionInt.x)
        && readDirectStatus(directSeedOriginY) == uint(cameraPositionInt.y)
        && readDirectStatus(directSeedOriginZ) == uint(cameraPositionInt.z)
        && readDirectStatus(directSeedDomain) == secondaryDomainStamp();
}

bool currentSecondaryRepairMatches() {
    return readDirectStatus(directRepairFrame) == uint(frameCounter);
}

bool currentSecondarySolveIsPublished() {
    return publishedDirectSceneMatches(frameCounter) && readDirectStatus(directSeedFrame) == uint(frameCounter)
        && readDirectStatus(directDomainStamp) == secondaryDomainStamp()
        && (readDirectStatus(directFlags) == 0u || (readDirectStatus(directIntervalPublished) != 0u
            && readDirectStatus(directValidatedFrame) == uint(frameCounter)
            && readDirectStatus(directEnclosureFailure) == 0u));
}

ivec4 previousSecondaryDomainBounds() {
    return ivec4((uvec4(readDirectStatus(directDomainStamp)) >> uvec4(0u, 8u, 16u, 24u)) & 255u) - 1;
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
