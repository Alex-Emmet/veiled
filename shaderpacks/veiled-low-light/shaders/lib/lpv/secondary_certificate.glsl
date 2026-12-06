#ifndef VEILED_SECONDARY_CERTIFICATE_GLSL
#define VEILED_SECONDARY_CERTIFICATE_GLSL

const int secondaryBrickEdge = int(VEILED_LPV_BRICK_EDGE);
const int secondaryBrickFields = int(VEILED_LPV_BRICK_FIELDS);
const int secondaryBrickCount = LPV_SIZE / secondaryBrickEdge + 1;
const int brickWorldX = 0;
const int brickWorldY = 1;
const int brickWorldZ = 2;
const int brickEpochLow = 3;
const int brickEpochHigh = 4;
const int brickMaterial = 5;
const int brickScene = 6;
const int brickFrame = 7;
// Eight four-bit ages share each word. Zero means the cell is uncertified.
const int brickAges = 8;
const int brickCellsPerAgeWord = 8;
const uint brickAgeMask = 15u;

ivec3 secondaryBrick(ivec3 world) {
    return (world - (world & (secondaryBrickEdge - 1))) / secondaryBrickEdge;
}

ivec2 secondaryBrickAddress(ivec3 brick, int frame) {
    ivec3 slot = brick % secondaryBrickCount;
    slot += ivec3(lessThan(slot, ivec3(0))) * secondaryBrickCount;
    return ivec2(slot.x * secondaryBrickFields,
        1 + slot.y + secondaryBrickCount * (slot.z + secondaryBrickCount * (frame & 1)));
}

uint readSecondaryBrick(ivec2 address, int field) {
    ivec2 texel = address + ivec2(field, 0);
#ifdef DIRECT_STATUS_WRITE
    return imageLoad(veiledDirectStatus, texel).r;
#else
    return texelFetch(veiledDirectStatusTex, texel, 0).r;
#endif
}

bool secondaryBrickMatches(ivec2 address, ivec3 world, int frame) {
    return readSecondaryBrick(address, brickFrame) == uint(frame)
        && readSecondaryBrick(address, brickWorldX) == uint(world.x)
        && readSecondaryBrick(address, brickWorldY) == uint(world.y)
        && readSecondaryBrick(address, brickWorldZ) == uint(world.z)
        && readSecondaryBrick(address, brickEpochLow) == uint(veiledRenderEpoch.x)
        && readSecondaryBrick(address, brickEpochHigh) == uint(veiledRenderEpoch.y)
        && readSecondaryBrick(address, brickMaterial) == lpvMaterialStamp();
}

uint secondaryCellMaturity(ivec3 cell) {
    ivec3 world = cell + cameraPositionInt - lpvSize / 2;
    ivec3 brick = secondaryBrick(world);
    ivec2 address = secondaryBrickAddress(brick, frameCounter);
    ivec3 local = world & (secondaryBrickEdge - 1);
    int index = local.x + secondaryBrickEdge * (local.y + secondaryBrickEdge * local.z);
    uint ages = readSecondaryBrick(address, brickAges + index / brickCellsPerAgeWord);
    uint age = (ages >> (4 * (index % brickCellsPerAgeWord))) & brickAgeMask;
    if (age == 0u || !secondaryBrickMatches(address, brick, frameCounter)
            || readSecondaryBrick(address, brickScene) != uint(veiledOpticalHistoryGeneration)) return 0u;
    return age;
}

#endif
