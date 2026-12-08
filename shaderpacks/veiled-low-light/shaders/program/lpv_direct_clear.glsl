#ifdef VEILED_SECONDARY_LIGHT_ACTIVE
#define DIRECT_STATUS_WRITE
#define DIRECT_STATUS_PUBLISH
#include "/lib/skylight.glsl"
#include "/lib/lpv/direct_status.glsl"
#include "/lib/lpv/secondary_domain.glsl"

uniform bool veiledOpticalAnimatedAtlas;

layout(local_size_x = 1) in;
const ivec3 workGroups = ivec3(1, 1, 1);

void main() {
    uint reuse = 0u;
    if (opticalBaselineDescriptorMatches() && previousDirectPublicationMatches()) {
        uint previousGeneration = readDirectStatus(directSceneGeneration);
        uint generation = uint(veiledOpticalHistoryGeneration);
        bool unchanged = previousGeneration == generation;
        bool sameOrigin = all(equal(directPublicationOrigin(), cameraPositionInt));
        if (unchanged && sameOrigin) reuse |= directReuseSources;
        uvec3 sky = uvec3(readDirectStatus(directSkyRed), readDirectStatus(directSkyGreen),
            readDirectStatus(directSkyBlue));
        if (!veiledOpticalAnimatedAtlas && readDirectStatus(directCutoutDependency) == 0u) {
            if (unchanged && sameOrigin && readDirectStatus(directDomainStamp) == secondaryDomainStamp()
                    && all(equal(sky, floatBitsToUint(skyIrradiance()))) && !secondaryCelestialActive()
                    && readDirectStatus(directPublishedCelestial) == 0u) {
                if (readDirectStatus(directFlags) == 0u) reuse |= directReuseSecondary;
            }
            if (unchanged || (generation == previousGeneration + 1u
                    && all(lessThanEqual(veiledDirtySeedMin, veiledDirtySeedMax)))) {
                reuse |= directReuseCleanSeeds;
            }
        }
    }
    writeDirectStatus(directReuse, reuse);
    writeDirectStatus(directSeedFrame, 0xffffffffu);
    writeDirectStatus(directResidualFrame, 0xffffffffu);
    writeDirectStatus(directInflationFrame, 0xffffffffu);
    writeDirectStatus(directRepairFrame, 0xffffffffu);
    writeDirectStatus(directValidatedFrame, 0xffffffffu);
    writeDirectStatus(directEnclosureFailure, 0u);
    writeDirectStatus(directLowerViolation, 0u);
    writeDirectStatus(directUpperViolation, 0u);
    if ((reuse & directReuseSources) == 0u) {
        writeDirectStatus(directSourceFlags, 0u);
        writeDirectStatus(directCutoutDependency, 0u);
        writeDirectStatus(directPossibleEmitterCount, 0u);
    }
    if ((reuse & directReuseSecondary) == 0u) {
        writeDirectStatus(directFlags, opticalBaselineDescriptorMatches() ? 0u : directMissingBaseline);
        writeDirectStatus(directSeedMaximum, 0u);
        writeDirectStatus(directResidualMaximum, 0u);
        writeDirectStatus(directStorageDeltaMaximum, 0u);
    }
}
#endif
