#ifndef VEILED_LPV_RECEIVER_SOURCES_GLSL
#define VEILED_LPV_RECEIVER_SOURCES_GLSL

#include "/lib/lpv/direct_status.glsl"
#include "/lib/lpv/light_sources.glsl"
#include "/lib/lpv/direct_domain.glsl"

const int receiverRegionEdge = int(VEILED_LPV_RECEIVER_REGION_EDGE);
const int receiverRegionsPerAxis = LPV_SIZE / receiverRegionEdge;
const int receiverRegionCount = receiverRegionsPerAxis * receiverRegionsPerAxis * receiverRegionsPerAxis;
const int receiverHeaderWords = int(VEILED_LPV_RECEIVER_HEADER_WORDS);
const int receiverEntryStart = receiverRegionCount * receiverHeaderWords;
const uint receiverEntryCapacity = uint(receiverRegionCount) * VEILED_LPV_RECEIVER_REGION_CAPACITY;
const int receiverListStartRow = lpvLightBinsPerAxis * lpvLightBinsPerAxis * lpvLightBinsPerAxis;

const int receiverHeaderOffset = 0;
const int receiverHeaderCount = 1;
const int receiverHeaderStatus = 2;
const int receiverHeaderGeneration = 3;
const int receiverHeaderWorldMin = 4;
const int receiverHeaderLayout = 7;
const int receiverHeaderMaterial = 8;
const int receiverHeaderWorldEpoch = 9;

const uint receiverListPending = 0u;
const uint receiverListComplete = 1u;
const uint receiverListIncomplete = 2u;
const uint receiverListOverflow = 3u;
const uint receiverListCounted = 4u;
const uint receiverListFilled = 5u;

ivec2 receiverListTexel(uint word) {
    const uint width = LPV_SIZE == VEILED_LPV_REFERENCE_SIZE
        ? VEILED_LPV_REFERENCE_SOURCE_ROW_WIDTH : VEILED_LPV_LIGHT_SOURCE_ROW_WIDTH;
    return ivec2(int(word % width), receiverListStartRow + int(word / width));
}

ivec2 receiverHeaderTexel(int region, int field) {
    return receiverListTexel(uint(region * receiverHeaderWords + field));
}

ivec2 receiverEntryTexel(uint entry) {
    return receiverListTexel(uint(receiverEntryStart) + entry);
}

ivec3 receiverRegionOffset() {
    return (lpvSize / 2 - cameraPositionInt) & (receiverRegionEdge - 1);
}

ivec3 receiverRegionWorldMin(ivec3 region) {
    return cameraPositionInt - lpvSize / 2 + receiverRegionOffset() + region * receiverRegionEdge;
}

int receiverRegionIndex(ivec3 region) {
    ivec3 world = receiverRegionWorldMin(region) / receiverRegionEdge;
    ivec3 slot = lpvWrappedWorldCell(world, receiverRegionsPerAxis);
    return slot.x + receiverRegionsPerAxis * (slot.y + receiverRegionsPerAxis * slot.z);
}

uint packReceiverSource(ivec3 source) {
    uvec3 world = uvec3(source + lpvLightWorldOrigin()) & 255u;
    return world.x | (world.y << 8u) | (world.z << 16u);
}

// Gradle asserts that the source domain extent fits this byte codec.
ivec3 unpackReceiverSource(uint entry) {
    ivec3 world = ivec3(uvec3(entry, entry >> 8u, entry >> 16u) & 255u);
    return lpvLightSourceFirstCell + ((world - lpvLightWorldOrigin() - lpvLightSourceFirstCell) & 255);
}

uint receiverHeader(int region, int field) {
    return lpvLightSourceWord(receiverHeaderTexel(region, field));
}

bool receiverHeaderMatches(ivec3 region, int index, uint sourceGeneration) {
    uvec3 worldMin = uvec3(receiverHeader(index, receiverHeaderWorldMin),
        receiverHeader(index, receiverHeaderWorldMin + 1), receiverHeader(index, receiverHeaderWorldMin + 2));
    uvec2 worldEpoch = uvec2(receiverHeader(index, receiverHeaderWorldEpoch),
        receiverHeader(index, receiverHeaderWorldEpoch + 1));
    return receiverHeader(index, receiverHeaderGeneration) == sourceGeneration
        && all(equal(worldMin, uvec3(receiverRegionWorldMin(region))))
        && all(equal(worldEpoch, uvec2(veiledRenderEpoch)))
        && receiverHeader(index, receiverHeaderMaterial) == lpvMaterialStamp()
        && receiverHeader(index, receiverHeaderLayout) == VEILED_LPV_RECEIVER_LAYOUT;
}

bool lightSourceBinOutsideReach(ivec3 bin, vec3 receiverLower, vec3 receiverUpper) {
    vec3 lower = vec3(lpvLightSourceCell(bin, 0));
    vec3 upper = lower + float(lpvLightBinSize);
    vec3 gap = max(max(lower - receiverUpper, receiverLower - upper), vec3(0.0));
    const float radiusSquared = directDiscoveryRadius * directDiscoveryRadius;
    // Unknown source cells have the full catalogue reach and model support allowance.
    return dot(gap, gap) > radiusSquared * (1.0 + 16.0 / 16777216.0);
}

#ifdef LPV_SOURCE_WRITE
void writeReceiverHeader(int region, int field, uint value) {
    imageStore(veiledLightSources, receiverHeaderTexel(region, field), uvec4(value));
}

bool receiverListRetained(ivec3 region, int index) {
    int prior = directDescriptorRow(frameCounter - 1);
    if (!veiledInteractiveView || !lightingIdentityMatches(prior, frameCounter - 1)
            || !receiverHeaderMatches(region, index, readLightingStatus(prior, directSceneGeneration))) return false;

    uint status = receiverHeader(index, receiverHeaderStatus);
    if (status != receiverListComplete && status != receiverListOverflow) return false;

    ivec3 lower = receiverRegionOffset() + region * receiverRegionEdge;
    ivec3 upper = lower + receiverRegionEdge;
    ivec3 firstCell = ivec3(floor(vec3(lower) - directDiscoveryRadius));
    ivec3 lastCell = ivec3(floor(vec3(upper) + directDiscoveryRadius));
    if (any(lessThan(firstCell, ivec3(0))) || any(greaterThanEqual(lastCell, lpvSize))) return false;

    ivec3 first = lpvLightBin(firstCell);
    ivec3 last = lpvLightBin(lastCell);
    for (int z = first.z; z <= last.z; ++z) {
        for (int y = first.y; y <= last.y; ++y) {
            for (int x = first.x; x <= last.x; ++x) {
                ivec3 bin = ivec3(x, y, z);
                if (lightSourceBinOutsideReach(bin, vec3(lower), vec3(upper))) continue;
                if (lpvLightSourceWord(ivec2(lpvLightSourceDirty, lpvLightBinRow(bin))) != 0u) return false;
            }
        }
    }
    return true;
}

// Visits admitted sources whose cell can lie within reach of any point in the region, in the reference bin order.
uint scanReceiverRegion(ivec3 region, bool fill, uint offset, uint limit, out uint status) {
    ivec3 lower = receiverRegionOffset() + region * receiverRegionEdge;
    ivec3 upper = lower + receiverRegionEdge;
    ivec3 firstCell = ivec3(floor(vec3(lower) - directDiscoveryRadius));
    ivec3 lastCell = ivec3(floor(vec3(upper) + directDiscoveryRadius));
    status = receiverListIncomplete;
    if (any(lessThan(firstCell, ivec3(0))) || any(greaterThanEqual(lastCell, lpvSize))) return 0u;

    ivec3 first = lpvLightBin(firstCell);
    ivec3 last = lpvLightBin(lastCell);
    uint count = 0u;
    for (int z = first.z; z <= last.z; ++z) {
        for (int y = first.y; y <= last.y; ++y) {
            for (int x = first.x; x <= last.x; ++x) {
                ivec3 bin = ivec3(x, y, z);
                if (lightSourceBinOutsideReach(bin, vec3(lower), vec3(upper))) continue;
                int row = lpvLightBinRow(bin);
                if (lpvLightSourceFlags(row) != 0u) return 0u;
                for (int group = 0; group < lpvLightSourceOccupancyWords; ++group) {
                    if (lpvLightSourceOccupancy(row, group, true) != 0u) return 0u;
                }
                for (int group = 0; group < lpvLightSourceOccupancyWords; ++group) {
                    uint occupied = lpvLightSourceOccupancy(row, group, false);
                    while (occupied != 0u) {
                        int word = group * 32 + lpvFirstLightSourceBit(occupied);
                        occupied &= occupied - 1u;
                        uint mask = lpvLightSourceMask(row, word, false);
                        while (mask != 0u) {
                            int bit = lpvFirstLightSourceBit(mask);
                            mask &= mask - 1u;
                            ivec3 source = lpvLightSourceCell(bin, word * 32 + bit);
                            // Integer gaps bound every receiver distance in the region from below without rounding.
                            vec3 gap = vec3(max(max(lower - source - 1, source - upper), ivec3(0)));
                            float radius = materialEmitterRange(opticalMaterial(source));
                            if (dot(gap, gap) >= radius * radius) continue;
                            if (fill && count < limit) {
                                imageStore(veiledLightSources, receiverEntryTexel(offset + count),
                                    uvec4(packReceiverSource(source)));
                            }
                            count++;
                        }
                    }
                }
            }
        }
    }
    status = receiverListCounted;
    return count;
}
#else
bool receiverSourceList(vec3 origin, out uint offset, out uint count) {
    ivec3 local = ivec3(floor(origin)) - receiverRegionOffset();
    ivec3 region = local / receiverRegionEdge;
    offset = 0u;
    count = 0u;
    if (any(lessThan(local, ivec3(0))) || any(greaterThanEqual(region, ivec3(receiverRegionsPerAxis)))) return false;
    int index = receiverRegionIndex(region);
    if (receiverHeader(index, receiverHeaderStatus) != receiverListComplete
            || !receiverHeaderMatches(region, index, uint(veiledOpticalSourceGeneration))) return false;
    offset = receiverHeader(index, receiverHeaderOffset);
    count = receiverHeader(index, receiverHeaderCount);
    return offset <= receiverEntryCapacity && count <= receiverEntryCapacity - offset;
}

ivec3 receiverListSource(uint offset, uint index) {
    return unpackReceiverSource(lpvLightSourceWord(receiverEntryTexel(offset + index)));
}
#endif

#endif
