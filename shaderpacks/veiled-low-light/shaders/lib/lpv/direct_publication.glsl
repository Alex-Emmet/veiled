#ifndef VEILED_LPV_DIRECT_PUBLICATION_GLSL
#define VEILED_LPV_DIRECT_PUBLICATION_GLSL

#include "/lib/lpv/direct_status.glsl"

uniform int veiledOpticalSourceGeneration;

int directDescriptorRow(int frame) {
    return int(VEILED_LPV_DIRECT_DESCRIPTOR_ROW) + (frame & 1);
}

bool directScenePublished(int frame) {
    int row = directDescriptorRow(frame);
    return opticalBaselineDescriptorMatches() && lightingIdentityMatches(row, frame)
        && all(equal(lightingPublicationOrigin(row), cameraPositionInt))
        && readLightingStatus(row, directSceneGeneration) == uint(veiledOpticalSourceGeneration);
}

#endif
