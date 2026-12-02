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
    if (opticalBaselineDescriptorMatches() && directPublicationMatches(frameCounter - 1)
            && all(equal(directPublicationOrigin(), cameraPositionInt))) {
        uint previousGeneration = readDirectStatus(directSceneGeneration);
        uint generation = uint(veiledOpticalHistoryGeneration);
        bool unchanged = previousGeneration == generation;
        if (unchanged) reuse |= directReuseSources;
        uvec3 sky = uvec3(readDirectStatus(directSkyRed), readDirectStatus(directSkyGreen),
            readDirectStatus(directSkyBlue));
        if (!veiledOpticalAnimatedAtlas && all(equal(sky, floatBitsToUint(skyIrradiance())))
                && readDirectStatus(directCutoutDependency) == 0u
                && readDirectStatus(directDomainStamp) == secondaryDomainStamp()) {
            if (unchanged) {
                if (readDirectStatus(directFlags) == 0u) reuse |= directReuseSecondary;
                if (readDirectStatus(directIntervalPublished) != 0u) reuse |= directReuseIntervals;
            }
            if (readDirectStatus(directIterateReusable) != 0u
                    && (unchanged || (generation == previousGeneration + 1u
                        && all(lessThanEqual(veiledDirtySeedMin, veiledDirtySeedMax))))) {
                reuse |= directReuseCleanSeeds;
            }
        }
    }
    writeDirectStatus(directReuse, reuse);
    if ((reuse & directReuseSources) == 0u) {
        writeDirectStatus(directSourceFlags, 0u);
        writeDirectStatus(directCutoutDependency, 0u);
        writeDirectStatus(directEmitterCount, 0u);
    }
    if ((reuse & directReuseSecondary) == 0u) {
        writeDirectStatus(directFlags, opticalBaselineDescriptorMatches() ? 0u : directMissingBaseline);
        writeDirectStatus(directSeedMaximum, 0u);
        writeDirectStatus(directResidualMaximum, 0u);
        writeDirectStatus(directStorageDeltaMaximum, 0u);
    }
}
#endif
