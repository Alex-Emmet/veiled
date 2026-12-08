#ifndef VEILED_LPV_LIGHT_SOURCES_GLSL
#define VEILED_LPV_LIGHT_SOURCES_GLSL

#include "/lib/lpv/direct_publication.glsl"
#include "/lib/lpv/optical_changes.glsl"

#ifdef VEILED_BLOCK_SHADOWS_ACTIVE
const int lpvLightBinSize = int(VEILED_LPV_LIGHT_BIN_SIZE);
// The raw emitter index spans the wide capture domain so near and wide consumers share one source set.
#ifdef VEILED_WIDE_LOCAL_LIGHTS_ACTIVE
const int lpvLightSourceDomainExtra = int(VEILED_WIDE_LOCAL_CAPTURE_EXTRA);
#else
const int lpvLightSourceDomainExtra = 0;
#endif
const ivec3 lpvLightSourceFirstCell = ivec3(-lpvLightSourceDomainExtra / 2);
const int lpvLightSourceExtent = LPV_SIZE + lpvLightSourceDomainExtra;
const int lpvLightBinsPerAxis = lpvLightSourceExtent / lpvLightBinSize + 1;
const int lpvLightSourceOccupancyWords = int(VEILED_LPV_LIGHT_SOURCE_OCCUPANCY_WORDS);
const int lpvLightSourceWords = int(VEILED_LPV_LIGHT_SOURCE_WORDS);
const int lpvLightSourceMaskStart = int(VEILED_LPV_LIGHT_SOURCE_MASK_START);
const int lpvLightSourceUncertaintyOffset = int(VEILED_LPV_LIGHT_SOURCE_UNCERTAINTY_OFFSET);

ivec3 lpvLightWorldOrigin() {
    return cameraPositionInt - lpvSize / 2;
}

ivec3 lpvLightBinOffset() {
    return (lpvLightWorldOrigin() + lpvLightSourceFirstCell) & (lpvLightBinSize - 1);
}

bool lpvLightSourceDomainInside(ivec3 cell) {
    ivec3 local = cell - lpvLightSourceFirstCell;
    return all(greaterThanEqual(local, ivec3(0))) && all(lessThan(local, ivec3(lpvLightSourceExtent)));
}

ivec3 lpvLightBin(ivec3 cell) {
    ivec3 shifted = cell - lpvLightSourceFirstCell + lpvLightBinOffset();
    return (shifted - (shifted & (lpvLightBinSize - 1))) / lpvLightBinSize;
}

int lpvLightSourceBit(ivec3 cell) {
    ivec3 local = (cell - lpvLightSourceFirstCell + lpvLightBinOffset()) & (lpvLightBinSize - 1);
    return local.x + lpvLightBinSize * (local.y + lpvLightBinSize * local.z);
}

ivec3 lpvLightWorldBin(ivec3 bin) {
    return (lpvLightWorldOrigin() + lpvLightSourceFirstCell - lpvLightBinOffset()) / lpvLightBinSize + bin;
}

int lpvLightBinRow(ivec3 bin) {
    ivec3 slot = lpvWrappedWorldCell(lpvLightWorldBin(bin), lpvLightBinsPerAxis);
    return slot.x + lpvLightBinsPerAxis * (slot.y + lpvLightBinsPerAxis * slot.z);
}

const int lpvLightSourceSummary = int(VEILED_LPV_LIGHT_SOURCE_SUMMARY_START);
const int lpvLightSourceCount = lpvLightSourceSummary;
const int lpvLightSourceCutouts = lpvLightSourceSummary + 1;
const int lpvLightSourceWorldBin = lpvLightSourceSummary + 2;
const int lpvLightSourceDirty = lpvLightSourceSummary + 5;
// Cells outside the near volume keep separate status so padding cannot invalidate near consumers.
const int lpvLightSourceOuterFlags = lpvLightSourceSummary + 6;
const int lpvLightSourceOuterCutouts = lpvLightSourceSummary + 7;

#ifdef LPV_SOURCE_WRITE
layout(r32ui) uniform uimage2D veiledLightSources;

void prepareLpvLightBin(ivec3 bin, bool retained) {
    int row = lpvLightBinRow(bin);
    imageStore(veiledLightSources, ivec2(lpvLightSourceDirty, row), uvec4(uint(!retained)));
    if (retained) return;

    for (int column = 0; column < lpvLightSourceWorldBin; ++column) {
        imageStore(veiledLightSources, ivec2(column, row), uvec4(0u));
    }
    imageStore(veiledLightSources, ivec2(lpvLightSourceOuterFlags, row), uvec4(0u));
    imageStore(veiledLightSources, ivec2(lpvLightSourceOuterCutouts, row), uvec4(0u));
    ivec3 world = lpvLightWorldBin(bin);
    for (int axis = 0; axis < 3; ++axis) {
        imageStore(veiledLightSources, ivec2(lpvLightSourceWorldBin + axis, row), uvec4(uint(world[axis])));
    }
}

void flagLpvLightBin(ivec3 bin, uint flags, bool outer) {
    imageAtomicOr(veiledLightSources, ivec2(outer ? lpvLightSourceOuterFlags : 0, lpvLightBinRow(bin)), flags);
}

void registerLpvLightSource(ivec3 cell, bool uncertain) {
    int index = lpvLightSourceBit(cell);
    int word = index / 32;
    int row = lpvLightBinRow(lpvLightBin(cell));
    int offset = uncertain ? lpvLightSourceUncertaintyOffset : 0;
    imageAtomicOr(veiledLightSources, ivec2(offset + lpvLightSourceMaskStart + word, row), 1u << uint(index & 31));
    imageAtomicOr(veiledLightSources, ivec2(offset + 1 + word / 32, row), 1u << uint(word & 31));
    imageAtomicAdd(veiledLightSources, ivec2(lpvLightSourceCount, row), 1u);
}

void flagLpvLightBinCutout(ivec3 bin, bool outer) {
    int column = outer ? lpvLightSourceOuterCutouts : lpvLightSourceCutouts;
    imageAtomicOr(veiledLightSources, ivec2(column, lpvLightBinRow(bin)), 1u);
}

uint lpvLightSourceWord(ivec2 texel) {
    return imageLoad(veiledLightSources, texel).r;
}
#else
uniform usampler2D veiledLightSourcesTex;

uint lpvLightSourceWord(ivec2 texel) {
    return texelFetch(veiledLightSourcesTex, texel, 0).r;
}
#endif

bool lpvLightBinMatches(ivec3 bin, int row) {
    ivec3 world = lpvLightWorldBin(bin);
    return all(equal(uvec3(world), uvec3(lpvLightSourceWord(ivec2(lpvLightSourceWorldBin, row)),
        lpvLightSourceWord(ivec2(lpvLightSourceWorldBin + 1, row)),
        lpvLightSourceWord(ivec2(lpvLightSourceWorldBin + 2, row)))));
}

bool lpvLightBinRetained(ivec3 bin) {
    int frame = frameCounter - 1;
    int prior = directDescriptorRow(frame);
    if (!veiledInteractiveView || !lightingIdentityMatches(prior, frame)
            || !lpvLightBinMatches(bin, lpvLightBinRow(bin))) return false;

    ivec3 first = lpvLightWorldBin(bin) * lpvLightBinSize;
    ivec3 last = first + lpvLightBinSize - 1;
    ivec3 currentOrigin = lpvLightWorldOrigin() + lpvLightSourceFirstCell;
    ivec3 previousOrigin = lightingPublicationOrigin(prior) - lpvSize / 2 + lpvLightSourceFirstCell;
    ivec3 clippedFirst = max(first, currentOrigin);
    ivec3 clippedLast = min(last, currentOrigin + lpvLightSourceExtent - 1);
    if (any(greaterThan(clippedFirst, clippedLast))
            || any(notEqual(clippedFirst, max(first, previousOrigin)))
            || any(notEqual(clippedLast, min(last, previousOrigin + lpvLightSourceExtent - 1)))) return false;

#ifdef VEILED_WIDE_LOCAL_LIGHTS_ACTIVE
    ivec3 nearOrigin = lpvLightWorldOrigin();
    ivec3 previousNearOrigin = lightingPublicationOrigin(prior) - lpvSize / 2;
    ivec3 nearFirst = max(first, nearOrigin);
    ivec3 nearLast = min(last, nearOrigin + lpvSize - 1);
    ivec3 previousNearFirst = max(first, previousNearOrigin);
    ivec3 previousNearLast = min(last, previousNearOrigin + lpvSize - 1);
    bool near = all(lessThanEqual(nearFirst, nearLast));
    bool previousNear = all(lessThanEqual(previousNearFirst, previousNearLast));
    if (near != previousNear || (near && (any(notEqual(nearFirst, previousNearFirst))
            || any(notEqual(nearLast, previousNearLast))))) return false;
#endif

    uint previousGeneration = readLightingStatus(prior, directSceneGeneration);
    uint generation = uint(veiledOpticalSourceGeneration);
    return generation == previousGeneration || (generation == previousGeneration + 1u
        && !opticalBoundsChanged(clippedFirst, clippedLast));
}

uint lpvLightSourceFlags(int row) {
    return lpvLightSourceWord(ivec2(0, row));
}

uint lpvLightSourceDomainFlags(int row) {
    return lpvLightSourceFlags(row) | lpvLightSourceWord(ivec2(lpvLightSourceOuterFlags, row));
}

uint lpvLightSourceMask(int row, int word, bool uncertain) {
    int offset = uncertain ? lpvLightSourceUncertaintyOffset : 0;
    return lpvLightSourceWord(ivec2(offset + lpvLightSourceMaskStart + word, row));
}

uint lpvLightSourceOccupancy(int row, int word, bool uncertain) {
    int offset = uncertain ? lpvLightSourceUncertaintyOffset : 0;
    return lpvLightSourceWord(ivec2(offset + 1 + word, row));
}

int lpvFirstLightSourceBit(uint mask) {
    int bit = 0;
    for (int width = 16; width != 0; width /= 2) {
        uint lower = (1u << uint(width)) - 1u;
        if ((mask & lower) != 0u) continue;
        mask >>= uint(width);
        bit += width;
    }
    return bit;
}

ivec3 lpvLightSourceCell(ivec3 bin, int bit) {
    ivec3 local = ivec3(bit % lpvLightBinSize, bit / lpvLightBinSize % lpvLightBinSize,
        bit / (lpvLightBinSize * lpvLightBinSize));
    return bin * lpvLightBinSize + local - lpvLightBinOffset() + lpvLightSourceFirstCell;
}
#endif

#endif
