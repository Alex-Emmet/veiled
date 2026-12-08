#ifdef VEILED_SECONDARY_LIGHT_ACTIVE
#define DIRECT_STATUS_WRITE
#include "/lib/lpv/direct_status.glsl"
#include "/lib/lpv/secondary_domain.glsl"
#include "/lib/lpv/interval.glsl"
#include "/lib/lpv/secondary_certificate.glsl"
#include "/lib/lpv/optical_changes.glsl"

layout(local_size_x = 4, local_size_y = 4, local_size_z = 4) in;
uniform sampler3D veiledSecondaryATex;

const int ageWords = secondaryBrickFields - brickAges;
shared uint covered[ageWords];
shared uint retained[ageWords];
shared bool previousMatches;

void writeBrick(ivec2 address, int field, uint value) {
    imageStore(veiledDirectStatus, address + ivec2(field, 0), uvec4(value));
}

void main() {
    int index = int(gl_LocalInvocationIndex);
    ivec3 worldOrigin = cameraPositionInt - lpvSize / 2;
    ivec3 brick = lightingBrick(worldOrigin) + ivec3(gl_WorkGroupID);
    ivec3 cell = brick * lightingBrickEdge + ivec3(gl_LocalInvocationID) - worldOrigin;
    ivec2 previous = secondaryBrickAddress(brick, frameCounter - 1);
    if (index < ageWords) {
        covered[index] = 0u;
        retained[index] = 0u;
    }
    if (index == 0) {
        previousMatches = previousSecondaryDescriptorValid()
            && secondaryBrickMatches(previous, brick, frameCounter - 1);
    }
    barrier();

    bool intervals = currentSecondary(directIntervalPublished) != 0u;
    if (currentSecondarySolveIsPublished() && secondaryCellInSolveDomain(cell) && opticalCellKnown(cell)
            && materialTransportKind(opticalMaterial(cell)) == OPTICAL_TRANSPORT_EXACT) {
        vec4 field = texelFetch(veiledSecondaryATex, cell, 0);
        float error = intervals ? field.a
            : uintBitsToFloat(currentSecondary(directResidualMaximum)) / (1.0 - secondaryContractionUpper);
        if (validStoredSecondaryInterval(field) && error <= secondaryRadianceBudget) {
            int word = index / brickCellsPerAgeWord;
            uint bit = 1u << (index % brickCellsPerAgeWord);
            atomicOr(covered[word], bit);
            uint generation = uint(veiledOpticalHistoryGeneration);
            uint prior = previousSecondary(directSceneGeneration);
            ivec3 world = worldOrigin + cell;
            if (previousMatches && (prior == generation || (prior + 1u == generation
                    && !opticalBoundsChanged(world - secondarySeedDependencyGuard, world + secondarySeedDependencyGuard)))) {
                atomicOr(retained[word], bit);
            }
        }
    }
    barrier();

    ivec2 address = secondaryBrickAddress(brick, frameCounter);
    if (index < ageWords) {
        uint mask = covered[index];
        uint prior = retained[index] != 0u ? readSecondaryBrick(previous, brickAges + index) : 0u;
        uint ages = 0u;
        for (int bit = 0; mask != 0u && bit < brickCellsPerAgeWord; ++bit, mask >>= 1u) {
            if ((mask & 1u) == 0u) continue;
            int shift = 4 * bit;
            uint oldAge = (retained[index] & (1u << bit)) != 0u ? (prior >> shift) & brickAgeMask : 0u;
            uint age = min(oldAge + 1u, directReadyFrames + 4u);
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
