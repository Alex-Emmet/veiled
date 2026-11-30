#ifdef VEILED_SECONDARY_LIGHT_ACTIVE
#define DIRECT_STATUS_WRITE
#define DIRECT_STATUS_PUBLISH
#include "/lib/lpv/direct_status.glsl"

layout(local_size_x = 1) in;
const ivec3 workGroups = ivec3(1, 1, 1);

void main() {
    writeDirectStatus(directFlags, opticalBaselineDescriptorMatches() ? 0u : directMissingBaseline);
    writeDirectStatus(directSourceFlags, 0u);
    writeDirectStatus(directSeedMaximum, 0u);
    writeDirectStatus(directResidualMaximum, 0u);
    writeDirectStatus(directStorageDeltaMaximum, 0u);
}
#endif
