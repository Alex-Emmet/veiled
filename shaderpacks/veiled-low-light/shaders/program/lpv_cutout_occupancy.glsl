#ifdef VEILED_BLOCK_SHADOWS_ACTIVE
#define DIRECT_STATUS_WRITE
#include "/lib/lpv/cutout_occupancy.glsl"

layout(local_size_x = 4, local_size_y = 4, local_size_z = 4) in;
shared uint brickFlags;

void main() {
    if (gl_LocalInvocationIndex == 0u) brickFlags = 0u;
    barrier();

    ivec3 worldOrigin = cameraPositionInt - lpvSize / 2;
    ivec3 brick = lightingBrick(worldOrigin) + ivec3(gl_WorkGroupID);
    ivec3 cell = brick * lightingBrickEdge + ivec3(gl_LocalInvocationID) - worldOrigin;
    uint flags = 0u;
    if (!opticalBaselineDescriptorMatches() || !opticalCellKnown(cell)) {
        flags = cutoutBrickUnknown;
    } else if (materialShape(opticalMaterial(cell)) == OPTICAL_CROSS_PLANE) {
        flags = cutoutBrickHasPlane;
        if (!blockCutoutRecordUsable(cell)) flags |= cutoutBrickMissingRecord;
    }

    atomicOr(brickFlags, flags);
    barrier();
    if (gl_LocalInvocationIndex == 0u) {
        imageStore(veiledDirectStatus, cutoutBrickAddress(brick), uvec4(brickFlags));
    }
}
#endif
