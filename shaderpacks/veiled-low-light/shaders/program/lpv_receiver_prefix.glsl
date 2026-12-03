#ifdef VEILED_SECONDARY_LIGHT_ACTIVE
#define LPV_SOURCE_WRITE
#include "/lib/lpv/receiver_sources.glsl"

layout(local_size_x = 256) in;
const ivec3 workGroups = ivec3(1, 1, 1);

shared uint receiverPartial[256];

void main() {
    if (!receiverListsRebuilt()) return;
    int thread = int(gl_LocalInvocationID.x);
    const int perThread = (receiverRegionCount + 255) / 256;
    int begin = thread * perThread;
    int end = min(begin + perThread, receiverRegionCount);

    uint sum = 0u;
    for (int region = begin; region < end; ++region) {
        if (lpvLightSourceWord(receiverHeaderTexel(region, receiverHeaderStatus)) == receiverListCounted)
            sum += lpvLightSourceWord(receiverHeaderTexel(region, receiverHeaderCount));
    }
    receiverPartial[thread] = sum;
    barrier();
    if (thread == 0) {
        uint running = 0u;
        for (int index = 0; index < 256; ++index) {
            uint value = receiverPartial[index];
            receiverPartial[index] = running;
            // Saturate so an exhausted capacity cannot wrap into an accepted offset.
            running = value > receiverEntryCapacity - min(running, receiverEntryCapacity)
                ? receiverEntryCapacity + 1u : running + value;
        }
    }
    barrier();

    uint offset = receiverPartial[thread];
    for (int region = begin; region < end; ++region) {
        if (lpvLightSourceWord(receiverHeaderTexel(region, receiverHeaderStatus)) != receiverListCounted) continue;
        uint count = lpvLightSourceWord(receiverHeaderTexel(region, receiverHeaderCount));
        if (offset > receiverEntryCapacity || count > receiverEntryCapacity - offset) {
            writeReceiverHeader(region, receiverHeaderStatus, receiverListOverflow);
            offset = receiverEntryCapacity + 1u;
            continue;
        }
        writeReceiverHeader(region, receiverHeaderOffset, offset);
        offset += count;
    }
}
#endif
