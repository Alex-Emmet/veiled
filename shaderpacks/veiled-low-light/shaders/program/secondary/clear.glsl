#ifdef VEILED_SECONDARY_LIGHT_ACTIVE
#define DIRECT_STATUS_WRITE
#define DIRECT_STATUS_PUBLISH
#include "/lib/lpv/secondary_domain.glsl"
#include "/lib/lpv/optical_changes.glsl"

layout(local_size_x = 1) in;
const ivec3 workGroups = ivec3(1, 1, 1);

void main() {
    int prior = directDescriptorRow(frameCounter - 1);
    uint reuse = 0u;
    if (opticalBaselineDescriptorMatches() && previousSecondaryDescriptorValid()) {
        uint previousGeneration = previousSecondary(directSceneGeneration);
        uint generation = uint(veiledOpticalHistoryGeneration);
        bool unchanged = previousGeneration == generation;
        bool sameOrigin = all(equal(previousSecondaryOrigin(), cameraPositionInt));
        uvec3 sky = uvec3(previousSecondary(directSkyRed), previousSecondary(directSkyGreen),
            previousSecondary(directSkyBlue));
        uint dependencies = previousSecondary(secondaryEnvironmentDependencies);
        bool environmentReusable = dependencies == 0u
            || ((dependencies & secondaryEnvironmentUnknown) == 0u
                && all(equal(sky, floatBitsToUint(skyIrradiance()))) && !secondaryCelestialActive());
        if (unchanged && sameOrigin && previousSecondary(directDomainStamp) == secondaryDomainStamp()
                && readLightingStatus(prior, directCutoutDependency) == 0u
                && previousSecondary(secondaryPendingSeeds) == 0u
                && environmentReusable) {
            if (previousSecondary(directFlags) == 0u && !secondaryCelestialActive()
                    && previousSecondary(directPublishedCelestial) == 0u) reuse |= directReuseSecondary;
        }
        if (unchanged || (generation == previousGeneration + 1u && opticalChangeFootprintKnown())) {
            reuse |= directReuseCleanSeeds;
        }
    }
    bool retainSolve = (reuse & directReuseSecondary) != 0u;
    uint flags = opticalBaselineDescriptorMatches() ? 0u : directMissingBaseline;
    for (int field = directLowerViolation; field <= directRepairFrame; field++) {
        writeLightingStatus(secondaryWorkRow, field, field >= directResidualFrame ? ~0u : 0u);
    }
    writeLightingStatus(secondaryWorkRow, directReuse, reuse);
    writeLightingStatus(secondaryWorkRow, secondaryPendingSeeds, 0u);
    writeLightingStatus(secondaryWorkRow, secondaryEnvironmentDependencies,
        retainSolve ? previousSecondary(secondaryEnvironmentDependencies) : 0u);
    writeLightingStatus(secondaryWorkRow, directFlags, retainSolve ? previousSecondary(directFlags) : flags);
    writeLightingStatus(secondaryWorkRow, directSeedMaximum, retainSolve ? previousSecondary(directSeedMaximum) : 0u);
    writeLightingStatus(secondaryWorkRow, directResidualMaximum, retainSolve ? previousSecondary(directResidualMaximum) : 0u);
    writeLightingStatus(secondaryWorkRow, directStorageDeltaMaximum,
        retainSolve ? previousSecondary(directStorageDeltaMaximum) : 0u);
}
#endif
