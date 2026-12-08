#ifndef VEILED_LPV_SECONDARY_PUBLICATION_GLSL
#define VEILED_LPV_SECONDARY_PUBLICATION_GLSL

#include "/lib/lpv/direct_publication.glsl"

const int secondaryWorkRow = int(VEILED_LPV_SECONDARY_WORK_ROW);

int secondaryDescriptorRow(int frame) {
    return int(VEILED_LPV_SECONDARY_DESCRIPTOR_ROW) + (frame & 1);
}

uint readSecondaryWork(int field) {
    return readLightingStatus(secondaryWorkRow, field);
}

uint previousSecondary(int field) {
    return readLightingStatus(secondaryDescriptorRow(frameCounter - 1), field);
}

uint currentSecondary(int field) {
    return readLightingStatus(secondaryDescriptorRow(frameCounter), field);
}

bool previousSecondaryDescriptorValid() {
    int frame = frameCounter - 1;
    return veiledInteractiveView && lightingIdentityMatches(secondaryDescriptorRow(frame), frame);
}

ivec3 previousSecondaryOrigin() {
    return lightingPublicationOrigin(secondaryDescriptorRow(frameCounter - 1));
}

bool currentSecondaryDescriptorValid() {
    int row = secondaryDescriptorRow(frameCounter);
    return directScenePublished(frameCounter) && lightingIdentityMatches(row, frameCounter)
        && all(equal(lightingPublicationOrigin(row), cameraPositionInt))
        && currentSecondary(directSceneGeneration) == uint(veiledOpticalHistoryGeneration);
}

bool currentSecondarySolveIsPublished() {
    return currentSecondaryDescriptorValid()
        && ((currentSecondary(secondaryPendingSeeds) == 0u && currentSecondary(directFlags) == 0u)
            || currentSecondary(directIntervalPublished) != 0u);
}

#endif
