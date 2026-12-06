#ifdef VEILED_BLOCK_SHADOWS_ACTIVE
#define LPV_SOURCE_WRITE
#include "/lib/lpv/receiver_sources.glsl"

layout(local_size_x = 4, local_size_y = 4, local_size_z = 4) in;

void main() {
    ivec3 region = ivec3(gl_GlobalInvocationID);
    if (!opticalBaselineDescriptorMatches() || any(greaterThanEqual(region, ivec3(receiverRegionsPerAxis)))) return;
    int index = receiverRegionIndex(region);
    if (lpvLightSourceWord(receiverHeaderTexel(index, receiverHeaderStatus)) != receiverListCounted) return;
    uint offset = lpvLightSourceWord(receiverHeaderTexel(index, receiverHeaderOffset));
    uint expected = lpvLightSourceWord(receiverHeaderTexel(index, receiverHeaderCount));
    uint status;
    if (offset > receiverEntryCapacity || expected > receiverEntryCapacity - offset) {
        writeReceiverHeader(index, receiverHeaderStatus, receiverListOverflow);
        return;
    }
    uint count = scanReceiverRegion(region, true, offset, expected, status);
    writeReceiverHeader(index, receiverHeaderStatus,
        status == receiverListCounted && count == expected ? receiverListFilled : receiverListIncomplete);
}
#endif
