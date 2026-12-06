#ifdef VEILED_BLOCK_SHADOWS_ACTIVE
#define LPV_SOURCE_WRITE
#include "/lib/lpv/receiver_sources.glsl"

layout(local_size_x = 4, local_size_y = 4, local_size_z = 4) in;

void main() {
    ivec3 region = ivec3(gl_GlobalInvocationID);
    if (!opticalBaselineDescriptorMatches() || any(greaterThanEqual(region, ivec3(receiverRegionsPerAxis)))) return;
    int index = receiverRegionIndex(region);
    if (receiverHeader(index, receiverHeaderLayout) == VEILED_LPV_RECEIVER_LAYOUT) return;
    uint status = receiverHeader(index, receiverHeaderStatus);
    if (status != receiverListFilled && status != receiverListOverflow) return;
    writeReceiverHeader(index, receiverHeaderGeneration, uint(veiledOpticalSourceGeneration));
    uvec3 worldMin = uvec3(receiverRegionWorldMin(region));
    writeReceiverHeader(index, receiverHeaderWorldMin, worldMin.x);
    writeReceiverHeader(index, receiverHeaderWorldMin + 1, worldMin.y);
    writeReceiverHeader(index, receiverHeaderWorldMin + 2, worldMin.z);
    writeReceiverHeader(index, receiverHeaderWorldEpoch, uint(veiledRenderEpoch.x));
    writeReceiverHeader(index, receiverHeaderWorldEpoch + 1, uint(veiledRenderEpoch.y));
    writeReceiverHeader(index, receiverHeaderMaterial, lpvMaterialStamp());
    writeReceiverHeader(index, receiverHeaderLayout, VEILED_LPV_RECEIVER_LAYOUT);
    writeReceiverHeader(index, receiverHeaderStatus, status == receiverListFilled ? receiverListComplete : status);
}
#endif
