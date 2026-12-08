#ifdef VEILED_SECONDARY_LIGHT_ACTIVE
#define DIRECT_STATUS_WRITE
#include "/lib/lpv/secondary_transport.glsl"

layout(local_size_x = 4, local_size_y = 4, local_size_z = 4) in;
layout(rgba32f) uniform writeonly image3D SECONDARY_OUTPUT;

void main() {
    if ((readDirectStatus(directReuse) & directReuseSecondary) != 0u) return;
    ivec3 cell = ivec3(gl_GlobalInvocationID);
    vec4 value = vec4(0.0);
    if (secondaryUsesIntervals()) {
        if (currentSecondaryRepairMatches() && !iterateSecondaryInterval(cell, value)) {
            rejectSecondaryEnclosure();
        }
    } else {
        value = vec4(secondaryStoredValue(iterateSecondary(cell)), 0.0);
    }
    imageStore(SECONDARY_OUTPUT, cell, value);
}
#endif
