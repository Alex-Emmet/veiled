#ifdef VEILED_SECONDARY_LIGHT_ACTIVE
#define DIRECT_STATUS_WRITE
#include "/lib/lpv/direct_status.glsl"
#include "/lib/lpv/secondary_domain.glsl"
#include "/lib/lpv/secondary_certificate.glsl"
#include "/lib/lpv/interval.glsl"

layout(local_size_x = 4, local_size_y = 4, local_size_z = 4) in;
uniform sampler3D veiledSecondaryATex;

shared uvec2 covered;
shared uint maximumError;

void writeBrick(ivec2 address, int field, uint value) {
    imageStore(veiledDirectStatus, address + ivec2(field, 0), uvec4(value));
}

void main() {
    uint index = gl_LocalInvocationIndex;
    if (index == 0u) {
        covered = uvec2(0u);
        maximumError = 0u;
    }
    barrier();

    ivec3 worldOrigin = cameraPositionInt - lpvSize / 2;
    ivec3 brick = secondaryBrick(worldOrigin) + ivec3(gl_WorkGroupID);
    ivec3 cell = brick * secondaryBrickEdge + ivec3(gl_LocalInvocationID) - worldOrigin;
    bool intervals = readDirectStatus(directIntervalPublished) != 0u;
    if (currentSecondarySolveIsPublished() && secondaryCellInSolveDomain(cell) && opticalCellKnown(cell)
            && materialTransportKind(opticalMaterial(cell)) == OPTICAL_TRANSPORT_EXACT) {
        vec4 field = texelFetch(veiledSecondaryATex, cell, 0);
        float error = intervals ? field.a
            : uintBitsToFloat(readDirectStatus(directResidualMaximum)) / (1.0 - secondaryContractionUpper);
        if (validStoredSecondaryInterval(field) && error <= secondaryRadianceBudget) {
            atomicOr(covered[index / 32u], 1u << (index & 31u));
            atomicMax(maximumError, floatBitsToUint(error));
        }
    }
    barrier();
    if (index != 0u) return;

    uint maturity = 0u;
    if (any(notEqual(covered, uvec2(0u)))) {
        ivec2 previous = secondaryBrickAddress(brick, frameCounter - 1);
        bool matches = readDirectStatus(directPreviousCertificate) != 0u
            && secondaryBrickMatches(previous, brick, frameCounter - 1)
            && readSecondaryBrick(previous, brickCoveredLow) == covered.x
            && readSecondaryBrick(previous, brickCoveredHigh) == covered.y;
        uint prior = matches ? readSecondaryBrick(previous, brickMaturity) : 0u;
        maturity = min(prior + 1u, directReadyFrames + 4u);
    }

    ivec2 address = secondaryBrickAddress(brick, frameCounter);
    writeBrick(address, brickWorldX, uint(brick.x));
    writeBrick(address, brickWorldY, uint(brick.y));
    writeBrick(address, brickWorldZ, uint(brick.z));
    writeBrick(address, brickEpochLow, uint(veiledRenderEpoch.x));
    writeBrick(address, brickEpochHigh, uint(veiledRenderEpoch.y));
    writeBrick(address, brickMaterial, lpvMaterialStamp());
    writeBrick(address, brickScene, uint(veiledOpticalHistoryGeneration));
    writeBrick(address, brickFrame, uint(frameCounter));
    writeBrick(address, brickCoveredLow, covered.x);
    writeBrick(address, brickCoveredHigh, covered.y);
    writeBrick(address, brickError, maximumError);
    writeBrick(address, brickFlags, readDirectStatus(directFlags));
    writeBrick(address, brickMaturity, maturity);
}
#endif
