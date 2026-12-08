#ifdef VEILED_SECONDARY_LIGHT_ACTIVE
#define DIRECT_STATUS_WRITE
#define DIRECT_STATUS_PUBLISH
#include "/lib/skylight.glsl"
#include "/lib/lpv/direct_status.glsl"
#include "/lib/lpv/secondary_domain.glsl"

layout(local_size_x = 1) in;
const ivec3 workGroups = ivec3(1, 1, 1);

void main() {
    uint flags = readDirectStatus(directFlags);
    writeDirectStatus(directPreviousCertificate, uint(previousDirectPublicationMatches()));
    bool seedsMatch = currentSecondarySeedsMatch();
    bool intervalMode = secondaryUsesIntervals();
    bool intervals = intervalMode && seedsMatch && currentSecondaryRepairMatches()
        && readDirectStatus(directValidatedFrame) == uint(frameCounter)
        && readDirectStatus(directEnclosureFailure) == 0u;
    if (!seedsMatch) flags |= directGenerationMismatch;
    if (intervalMode && !intervals) flags |= directInvalidNumeric;
    bool reusable = seedsMatch && flags == 0u;
    writeDirectStatus(directIterateReusable, reusable ? 1u : 0u);
    writeDirectStatus(directIntervalPublished, uint(intervals));
    if (!intervals && uintBitsToFloat(readDirectStatus(directResidualMaximum)) > secondaryResidualLimit) {
        flags |= directUnconverged;
        if (readDirectStatus(directStorageDeltaMaximum) == 0u) flags |= directPrecisionLimited;
    }
    writeDirectStatus(directFlags, flags);
    uint domain = secondaryDomainStamp();
    uint streak = veiledInteractiveView && publishedDirectSceneMatches(frameCounter - 1) && readDirectStatus(directDomainStamp) == domain
        ? readDirectStatus(directStreak) : 0u;
    bool complete = (reusable && flags == 0u) || intervals;
    writeDirectStatus(directStreak, complete ? min(streak + 1u, directReadyFrames + 4u) : 0u);
    writeDirectStatus(directFrame, seedsMatch ? uint(frameCounter) : 0xffffffffu);
    writeDirectStatus(directPublishedAbi, uint(veiledRendererAbi));
    writeDirectStatus(directPublishedCelestial, uint(secondaryCelestialActive()));
    writeDirectStatus(directWorldLow, uint(veiledRenderEpoch.x));
    writeDirectStatus(directWorldHigh, uint(veiledRenderEpoch.y));
    writeDirectStatus(directOriginX, uint(cameraPositionInt.x));
    writeDirectStatus(directOriginY, uint(cameraPositionInt.y));
    writeDirectStatus(directOriginZ, uint(cameraPositionInt.z));
    writeDirectStatus(directMaterialStamp, lpvMaterialStamp());
    writeDirectStatus(directSceneGeneration, uint(veiledOpticalHistoryGeneration));
    writeDirectStatus(directDomainStamp, domain);
    uvec3 sky = floatBitsToUint(skyIrradiance());
    writeDirectStatus(directSkyRed, sky.r);
    writeDirectStatus(directSkyGreen, sky.g);
    writeDirectStatus(directSkyBlue, sky.b);
}
#endif
