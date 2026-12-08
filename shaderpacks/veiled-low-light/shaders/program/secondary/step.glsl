#ifdef VEILED_SECONDARY_LIGHT_ACTIVE
#define DIRECT_STATUS_WRITE
#include "/lib/lpv/secondary_transport.glsl"

layout(local_size_x = 4, local_size_y = 4, local_size_z = 4) in;
layout(rgba32f) uniform writeonly image3D SECONDARY_OUTPUT;

void main() {
    if ((readSecondaryWork(directReuse) & directReuseSecondary) != 0u) return;
    if (readSecondaryWork(secondaryPendingSeeds) != 0u && !secondaryUsesIntervals()) return;
    ivec3 cell = ivec3(gl_GlobalInvocationID);
    vec4 value;
    if (secondaryUsesIntervals()) {
        if (readSecondaryWork(directRepairFrame) != uint(frameCounter)) return;
        if (!iterateSecondaryInterval(cell, value)) {
            rejectSecondaryEnclosure();
            return;
        }
    } else {
        value = vec4(secondaryStoredValue(iterateSecondary(cell)), 0.0);
    }
    imageStore(SECONDARY_OUTPUT, cell, value);
}
#endif
