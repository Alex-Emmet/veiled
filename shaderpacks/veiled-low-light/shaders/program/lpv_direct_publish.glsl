#ifdef VEILED_BLOCK_SHADOWS_ACTIVE
#define DIRECT_STATUS_WRITE
#define DIRECT_STATUS_PUBLISH
#include "/lib/lpv/light_sources.glsl"
#include "/lib/lpv/lantern_sources.glsl"

layout(local_size_x = 64) in;
const ivec3 workGroups = ivec3(1, 1, 1);
shared uvec3 binSummary[64];

void main() {
    if (!opticalBaselineDescriptorMatches()) return;

    uint lane = gl_LocalInvocationIndex;
    uvec3 summary = uvec3(0u);
    // Near status summarises bins that overlap the near volume; padded cells keep separate columns.
    ivec3 firstBin = lpvLightBin(ivec3(0));
    ivec3 count = lpvLightBin(lpvSize - 1) + 1 - firstBin;
    int total = count.x * count.y * count.z;
    for (int i = int(lane); i < total; i += int(gl_WorkGroupSize.x)) {
        ivec3 bin = firstBin + ivec3(i % count.x, i / count.x % count.y, i / (count.x * count.y));
        int binRow = lpvLightBinRow(bin);
        if (!lpvLightBinMatches(bin, binRow)) {
            summary.x |= directGenerationMismatch;
            continue;
        }
        summary.x |= lpvLightSourceFlags(binRow);
        summary.y += lpvLightSourceWord(ivec2(lpvLightSourceCount, binRow));
        summary.z |= lpvLightSourceWord(ivec2(lpvLightSourceCutouts, binRow));
    }

    binSummary[lane] = summary;
    barrier();
    for (uint stride = gl_WorkGroupSize.x / 2u; stride > 0u; stride /= 2u) {
        if (lane < stride) {
            uvec3 other = binSummary[lane + stride];
            summary = uvec3(summary.x | other.x, summary.y + other.y, summary.z | other.z);
            binSummary[lane] = summary;
        }
        barrier();
    }
    if (lane != 0u) return;

    uint flags = summary.x;
    uint emitters = summary.y;
    uint cutouts = summary.z;
    // Bin counts include raw proxies and padded cells, so emitters is a conservative upper bound.
    int lanternCount = veiledLanternCount();
    if (lanternCount < 0) flags |= directGenerationMismatch;
    for (int index = 0; index < lanternCount; ++index) {
        if (veiledLanternAdmitted(veiledLanternGroup(index), lanternCount)) emitters++;
    }

    int row = directDescriptorRow(frameCounter);
    writeDirectStatus(directSourceFlags, flags);
    writeDirectStatus(directCutoutDependency, cutouts);
    writeDirectStatus(directPossibleEmitterCount, emitters);
    writeLightingStatus(row, directSourceFlags, flags);
    writeLightingStatus(row, directCutoutDependency, cutouts);
    writeLightingStatus(row, directPossibleEmitterCount, emitters);
    writeLightingIdentity(row, uint(veiledOpticalSourceGeneration));
}
#endif
