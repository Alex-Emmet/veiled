#ifdef VEILED_WIDE_LOCAL_LIGHTS_ACTIVE
#define DIRECT_STATUS_WRITE
#define DIRECT_STATUS_PUBLISH
#include "/lib/lpv/wide_publication.glsl"

layout(local_size_x = 1) in;
const ivec3 workGroups = ivec3(1, 1, 1);

void main() {
    if (veiledInteractiveView && directScenePublished(frameCounter)) {
        writeLightingIdentity(wideDescriptorRow(frameCounter), uint(veiledOpticalHistoryGeneration));
    }
}
#endif
