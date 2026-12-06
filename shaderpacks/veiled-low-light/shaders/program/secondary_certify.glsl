#ifdef VEILED_SECONDARY_LIGHT_ACTIVE
#define DIRECT_STATUS_WRITE
#include "/lib/lpv/direct_status.glsl"
#include "/lib/lpv/secondary_domain.glsl"
#include "/lib/lpv/secondary_certificate.glsl"

layout(local_size_x = 4, local_size_y = 4, local_size_z = 4) in;
uniform sampler3D veiledSecondaryATex;

const int ageWords = secondaryBrickFields - brickAges;
shared uint covered[ageWords];
shared bool previousMatches;

void writeBrick(ivec2 address, int field, uint value) {
    imageStore(veiledDirectStatus, address + ivec2(field, 0), uvec4(value));
}

void main() {
    int index = int(gl_LocalInvocationIndex);
    ivec3 worldOrigin = cameraPositionInt - lpvSize / 2;
    ivec3 brick = secondaryBrick(worldOrigin) + ivec3(gl_WorkGroupID);
    ivec3 cell = brick * secondaryBrickEdge + ivec3(gl_LocalInvocationID) - worldOrigin;
    ivec2 previous = secondaryBrickAddress(brick, frameCounter - 1);
    if (index < ageWords) covered[index] = 0u;
    if (index == 0) {
        previousMatches = readDirectStatus(directPreviousCertificate) != 0u
            && secondaryBrickMatches(previous, brick, frameCounter - 1);
    }
    barrier();

    bool intervals = readDirectStatus(directIntervalPublished) != 0u;
    if (currentSecondarySolveIsPublished() && secondaryCellInSolveDomain(cell) && opticalCellKnown(cell)
            && materialTransportKind(opticalMaterial(cell)) == OPTICAL_TRANSPORT_EXACT) {
        float error = intervals ? texelFetch(veiledSecondaryATex, cell, 0).a
            : uintBitsToFloat(readDirectStatus(directResidualMaximum)) / (1.0 - secondaryContractionUpper);
        if (error <= secondaryRadianceBudget) {
            atomicOr(covered[index / brickCellsPerAgeWord], 1u << (index % brickCellsPerAgeWord));
        }
    }
    barrier();

    ivec2 address = secondaryBrickAddress(brick, frameCounter);
    if (index < ageWords) {
        uint mask = covered[index];
        uint prior = previousMatches && mask != 0u ? readSecondaryBrick(previous, brickAges + index) : 0u;
        uint ages = 0u;
        for (int bit = 0; mask != 0u && bit < brickCellsPerAgeWord; ++bit, mask >>= 1u) {
            if ((mask & 1u) == 0u) continue;
            int shift = 4 * bit;
            uint age = min(((prior >> shift) & brickAgeMask) + 1u, directReadyFrames + 4u);
            ages |= age << shift;
        }
        writeBrick(address, brickAges + index, ages);
    }
    if (index != 0) return;

    writeBrick(address, brickWorldX, uint(brick.x));
    writeBrick(address, brickWorldY, uint(brick.y));
    writeBrick(address, brickWorldZ, uint(brick.z));
    writeBrick(address, brickEpochLow, uint(veiledRenderEpoch.x));
    writeBrick(address, brickEpochHigh, uint(veiledRenderEpoch.y));
    writeBrick(address, brickMaterial, lpvMaterialStamp());
    writeBrick(address, brickScene, uint(veiledOpticalHistoryGeneration));
    writeBrick(address, brickFrame, uint(frameCounter));
}
#endif
