#ifdef VEILED_SECONDARY_LIGHT_ACTIVE
#define DIRECT_STATUS_WRITE
#define DIRECT_STATUS_PUBLISH
#include "/lib/lpv/direct_status.glsl"
#include "/lib/lpv/secondary_domain.glsl"
#include "/lib/lpv/interval.glsl"

layout(local_size_x = 4, local_size_y = 4, local_size_z = 4) in;
layout(rgba32f) uniform image3D veiledSecondaryB;

void main() {
    if (readSecondaryWork(directInflationFrame) != uint(frameCounter)) return;

    ivec3 cell = ivec3(gl_GlobalInvocationID);
    if (all(equal(cell, ivec3(0)))) writeLightingStatus(secondaryWorkRow, directRepairFrame, uint(frameCounter));
    if (!secondaryCellInSolveDomain(cell)) {
        imageStore(veiledSecondaryB, cell, vec4(0.0));
        return;
    }

    float bound = secondaryFieldBound();
    RadianceInterval candidate;
    vec4 stored = imageLoad(veiledSecondaryB, cell);
    if (!readBoundedSecondaryInterval(stored, bound, candidate)) {
        rejectSecondaryEnclosure();
        return;
    }

    float lower = uintBitsToFloat(readSecondaryWork(directLowerInflation));
    float upper = uintBitsToFloat(readSecondaryWork(directUpperInflation));
    precise vec3 difference = max(candidate.lower - vec3(lower), vec3(0.0));
    precise vec3 sum = candidate.upper + vec3(upper);
    RadianceInterval repaired = RadianceInterval(lowerSecondaryBound(difference),
        min(upperSecondaryBound(sum), vec3(bound)));
    stored = packSecondaryInterval(repaired);
    if (!validSecondaryNumber(sum) || !validSecondaryInterval(repaired) || !validStoredSecondaryInterval(stored)) {
        rejectSecondaryEnclosure();
        return;
    }
    imageStore(veiledSecondaryB, cell, stored);
}
#endif
