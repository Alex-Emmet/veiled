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
    bool valid = directScenePublished(frameCounter) && readSecondaryWork(directResidualFrame) == uint(frameCounter)
        && readSecondaryWork(directEnclosureFailure) == 0u
        && secondaryRepairInflation(uintBitsToFloat(readSecondaryWork(directLowerViolation)), lower)
        && secondaryRepairInflation(uintBitsToFloat(readSecondaryWork(directUpperViolation)), upper);
    if (!valid) {
        rejectSecondaryEnclosure();
        return;
    }
    writeLightingStatus(secondaryWorkRow, directLowerInflation, floatBitsToUint(lower));
    writeLightingStatus(secondaryWorkRow, directUpperInflation, floatBitsToUint(upper));
    writeLightingStatus(secondaryWorkRow, directInflationFrame, uint(frameCounter));
}
#endif
