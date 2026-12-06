#ifndef VEILED_LPV_WIDE_PUBLICATION_GLSL
#define VEILED_LPV_WIDE_PUBLICATION_GLSL

#include "/lib/lpv/direct_publication.glsl"
#include "/lib/lpv/volume_bricks.glsl"

const int wideScales[2] = int[2](int(VEILED_WIDE_LOCAL_INNER_SCALE), int(VEILED_WIDE_LOCAL_OUTER_SCALE));
const int wideExtents[2] = int[2](
    (LPV_SIZE + int(VEILED_WIDE_LOCAL_INNER_EXTRA)) / wideScales[0],
    (LPV_SIZE + int(VEILED_WIDE_LOCAL_CAPTURE_EXTRA)) / wideScales[1]);
const int wideDirections = int(VEILED_WIDE_LOCAL_DIRECTIONS);
#ifdef VEILED_SECONDARY_LIGHT_ACTIVE
const int wideDataStart = 3 * LPV_SIZE;
#else
const int wideDataStart = 0;
#endif

int wideDescriptorRow(int frame) {
    return lightingCertificateFirstRow + 2 * lightingBrickCount * lightingBrickCount + (frame & 1);
}

ivec3 wideFirstProbe(int level, ivec3 anchor) {
    int scale = wideScales[level];
    ivec3 lower = anchor - wideExtents[level] * scale / 2;
    return (lower - (lower & (scale - 1))) / scale;
}

ivec3 wideProbeAddress(int level, ivec3 probe, int direction) {
    int extent = wideExtents[level];
    ivec3 slot = lpvWrappedWorldCell(probe, extent);
    int offset = wideDataStart + (level == 0 ? 0 : wideDirections * wideExtents[0]);
    return slot + ivec3(offset + extent * direction, 0, 0);
}

bool wideFieldPublished() {
    int row = wideDescriptorRow(frameCounter);
    return veiledInteractiveView && directScenePublished(frameCounter) && lightingIdentityMatches(row, frameCounter)
        && all(equal(lightingPublicationOrigin(row), cameraPositionInt))
        && readLightingStatus(row, directSceneGeneration) == uint(veiledOpticalHistoryGeneration);
}

#endif
