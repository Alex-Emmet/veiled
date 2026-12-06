#ifndef VEILED_LPV_CUTOUT_OCCUPANCY_GLSL
#define VEILED_LPV_CUTOUT_OCCUPANCY_GLSL

#include "/lib/lpv/cutout_shadow.glsl"
#include "/lib/lpv/direct_publication.glsl"
#include "/lib/lpv/volume_bricks.glsl"

const uint cutoutBrickHasPlane = 1u;
const uint cutoutBrickUnknown = 2u;
const uint cutoutBrickMissingRecord = 4u;

ivec2 cutoutBrickAddress(ivec3 brick) {
    ivec3 slot = lightingBrickSlot(brick);
    return ivec2(slot.x, int(VEILED_LPV_CUTOUT_OCCUPANCY_ROW) + slot.y + lightingBrickCount * slot.z);
}

bool cutoutOwnerBoxCertifiedEmpty(ivec3 firstCell, ivec3 lastCell) {
    if (!lpvInside(firstCell) || !lpvInside(lastCell)) return false;

    ivec3 worldOrigin = cameraPositionInt - lpvSize / 2;
    ivec3 first = lightingBrick(worldOrigin + firstCell);
    ivec3 last = lightingBrick(worldOrigin + lastCell);
    for (int z = first.z; z <= last.z; ++z) {
        for (int y = first.y; y <= last.y; ++y) {
            for (int x = first.x; x <= last.x; ++x) {
                ivec2 address = cutoutBrickAddress(ivec3(x, y, z));
                if (readLightingStatus(address.y, address.x) != 0u) return false;
            }
        }
    }
    return true;
}

bool cutoutRegionCertifiedEmpty(vec3 origin, vec3 direction, float entry, float exit, bool summaryCurrent) {
    if (entry >= exit) return true;
    if (!summaryCurrent) return false;

    ivec3 firstCell, lastCell;
    cutoutOwnerCellBounds(origin, direction, entry, exit, firstCell, lastCell);
    if (any(greaterThan(firstCell, lastCell))) return true;

    return cutoutOwnerBoxCertifiedEmpty(firstCell, lastCell);
}

#endif
