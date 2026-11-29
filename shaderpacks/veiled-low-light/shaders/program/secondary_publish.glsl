#ifdef VEILED_SECONDARY_LIGHT_ACTIVE
#define DIRECT_STATUS_WRITE
#define DIRECT_STATUS_PUBLISH
#include "/lib/lpv/direct_status.glsl"

layout(local_size_x = 1) in;
const ivec3 workGroups = ivec3(1, 1, 1);

void main() {
    // No positive tolerance is authorized until stored-field error is measured on the target client.
    uint flags = readDirectStatus(directFlags) | readDirectStatus(directSourceFlags);
    if (readDirectStatus(directResidualMaximum) != 0u) flags |= directUnconverged;
    writeDirectStatus(directFlags, flags);
    uint streak = directPublicationMatches(frameCounter - 1) ? readDirectStatus(directStreak) : 0u;
    bool complete = opticalBaselineDescriptorMatches() && flags == 0u;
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
