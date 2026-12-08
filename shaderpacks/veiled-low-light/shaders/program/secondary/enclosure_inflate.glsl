#ifdef VEILED_SECONDARY_LIGHT_ACTIVE
#define DIRECT_STATUS_WRITE
#define DIRECT_STATUS_PUBLISH
#include "/lib/lpv/direct_status.glsl"
#include "/lib/lpv/secondary_domain.glsl"
#include "/lib/lpv/interval.glsl"

layout(local_size_x = 1) in;
const ivec3 workGroups = ivec3(1, 1, 1);

void main() {
    if (!secondaryUsesIntervals()) return;

    float lower, upper;
    bool valid = currentSecondarySeedsMatch() && readDirectStatus(directResidualFrame) == uint(frameCounter)
        && readDirectStatus(directEnclosureFailure) == 0u
        && secondaryRepairInflation(uintBitsToFloat(readDirectStatus(directLowerViolation)), lower)
        && secondaryRepairInflation(uintBitsToFloat(readDirectStatus(directUpperViolation)), upper);
    if (!valid) {
        rejectSecondaryEnclosure();
        return;
    }
    writeDirectStatus(directLowerInflation, floatBitsToUint(lower));
    writeDirectStatus(directUpperInflation, floatBitsToUint(upper));
    writeDirectStatus(directInflationFrame, uint(frameCounter));
}
#endif
