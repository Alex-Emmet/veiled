#ifdef VEILED_SECONDARY_LIGHT_ACTIVE
#define DIRECT_STATUS_WRITE
#define DIRECT_STATUS_PUBLISH
#include "/lib/lpv/direct_status.glsl"
#include "/lib/lpv/secondary_domain.glsl"

layout(local_size_x = 1) in;
const ivec3 workGroups = ivec3(1, 1, 1);

void main() {
    // Bound the secondary irradiance error before perception to 0.0002 using the stencil contraction.
    const float residualLimit = 0.0002 * (1.0 - secondaryRetention) / 3.141592653589793;
    uint flags = readDirectStatus(directFlags) | readDirectStatus(directSourceFlags);
    bool reusable = opticalBaselineDescriptorMatches() && flags == 0u;
    writeDirectStatus(directIterateReusable, reusable ? 1u : 0u);
    if (uintBitsToFloat(readDirectStatus(directResidualMaximum)) > residualLimit
            || uintBitsToFloat(readDirectStatus(directStorageDeltaMaximum)) > residualLimit) {
        flags |= directUnconverged;
    }
    writeDirectStatus(directFlags, flags);
    uint streak = directPublicationMatches(frameCounter - 1) ? readDirectStatus(directStreak) : 0u;
    bool complete = reusable && flags == 0u;
    writeDirectStatus(directStreak, complete ? min(streak + 1u, directReadyFrames + 4u) : 0u);
    writeDirectStatus(directFrame, uint(frameCounter));
    writeDirectStatus(directWorldLow, uint(veiledRenderEpoch.x));
    writeDirectStatus(directWorldHigh, uint(veiledRenderEpoch.y));
    writeDirectStatus(directOriginX, uint(cameraPositionInt.x));
    writeDirectStatus(directOriginY, uint(cameraPositionInt.y));
    writeDirectStatus(directOriginZ, uint(cameraPositionInt.z));
    writeDirectStatus(directMaterialStamp, lpvMaterialStamp());
}
#endif
