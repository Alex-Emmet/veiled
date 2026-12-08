#ifdef VEILED_SECONDARY_LIGHT_ACTIVE
#define DIRECT_STATUS_WRITE
#define DIRECT_STATUS_PUBLISH
#include "/lib/lpv/secondary_domain.glsl"

layout(local_size_x = 1) in;
const ivec3 workGroups = ivec3(1, 1, 1);

void main() {
    if (!directScenePublished(frameCounter)) return;

    int row = secondaryDescriptorRow(frameCounter);
    uint flags = readSecondaryWork(directFlags);
    bool intervals = secondaryUsesIntervals();
    uint pending = readSecondaryWork(secondaryPendingSeeds);
    bool reusable = flags == 0u && pending == 0u;
    uint residual = readSecondaryWork(directResidualMaximum);
    if (!intervals && uintBitsToFloat(residual) > secondaryResidualLimit) {
        flags |= directUnconverged;
        if (readSecondaryWork(directStorageDeltaMaximum) == 0u) flags |= directPrecisionLimited;
    }
    writeLightingStatus(row, directIterateReusable, uint(reusable));
    writeLightingStatus(row, directIntervalPublished, uint(intervals && readSecondaryWork(directRepairFrame) == uint(frameCounter)
            && readSecondaryWork(directEnclosureFailure) == 0u && (flags & directInvalidNumeric) == 0u));
    writeLightingStatus(row, directFlags, flags);
    writeLightingStatus(row, secondaryPendingSeeds, pending);
    writeLightingStatus(row, secondaryEnvironmentDependencies, readSecondaryWork(secondaryEnvironmentDependencies));
    writeLightingStatus(row, directSeedMaximum, readSecondaryWork(directSeedMaximum));
    writeLightingStatus(row, directResidualMaximum, residual);
    writeLightingStatus(row, directStorageDeltaMaximum, readSecondaryWork(directStorageDeltaMaximum));
    writeLightingStatus(row, directDomainStamp, secondaryDomainStamp());
    writeLightingStatus(row, directPublishedCelestial, uint(secondaryCelestialActive()));
    uvec3 sky = floatBitsToUint(skyIrradiance());
    writeLightingStatus(row, directSkyRed, sky.r);
    writeLightingStatus(row, directSkyGreen, sky.g);
    writeLightingStatus(row, directSkyBlue, sky.b);
    writeLightingIdentity(row, uint(veiledOpticalHistoryGeneration));
}
#endif
