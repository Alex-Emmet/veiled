#ifdef VEILED_BLOCK_SHADOWS_ACTIVE
#define LPV_SOURCE_WRITE
#include "/lib/lpv/receiver_sources.glsl"

layout(local_size_x = 4, local_size_y = 4, local_size_z = 4) in;

void main() {
    ivec3 region = ivec3(gl_GlobalInvocationID);
    if (!opticalBaselineDescriptorMatches() || any(greaterThanEqual(region, ivec3(receiverRegionsPerAxis)))) return;
    int index = receiverRegionIndex(region);
    if (receiverListRetained(region, index)) {
        writeReceiverHeader(index, receiverHeaderGeneration, uint(veiledOpticalSourceGeneration));
        return;
    }

    uint status;
    uint count = scanReceiverRegion(region, false, 0u, 0u, status);
    if (count > VEILED_LPV_RECEIVER_REGION_CAPACITY) status = receiverListOverflow;
    writeReceiverHeader(index, receiverHeaderOffset, uint(index) * VEILED_LPV_RECEIVER_REGION_CAPACITY);
    writeReceiverHeader(index, receiverHeaderCount, count);
    writeReceiverHeader(index, receiverHeaderStatus, status);
    writeReceiverHeader(index, receiverHeaderLayout, 0u);
}
#endif
