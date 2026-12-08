#ifndef VEILED_LPV_VOLUME_BRICKS_GLSL
#define VEILED_LPV_VOLUME_BRICKS_GLSL

#include "/lib/lpv/coordinates.glsl"

const int lightingBrickEdge = int(VEILED_LPV_BRICK_EDGE);
const int lightingBrickCount = LPV_SIZE / lightingBrickEdge + 1;
const int lightingCertificateFirstRow = int(VEILED_LPV_CUTOUT_OCCUPANCY_ROW) + lightingBrickCount * lightingBrickCount;

ivec3 lightingBrick(ivec3 world) {
    return (world - (world & (lightingBrickEdge - 1))) / lightingBrickEdge;
}

ivec3 lightingBrickSlot(ivec3 brick) {
    return lpvWrappedWorldCell(brick, lightingBrickCount);
}

#endif
