#ifndef VEILED_LOCAL_HISTORY_DESCRIPTOR_GLSL
#define VEILED_LOCAL_HISTORY_DESCRIPTOR_GLSL

#include "/lib/lpv/direct_status.glsl"
#include "/lib/temporal/jitter.glsl"
#include "/lib/atmosphere/environment.glsl"
#include "/lib/lighting/optical_history_ready.glsl"

uniform bool veiledOpticalAnimatedAtlas;
uniform int veiledOpticalVisibilityRevision;
uniform int veiledLocalHistoryOpticalEpoch;
uniform int veiledLocalHistoryViewEpoch;

const int localHistoryFrame = 0;
const int localHistoryWorld = 1;
const int localHistoryView = 2;
const int localHistoryExtent = 4;
const int localHistoryOpticalRevision = 6;
const int localHistoryMaterial = 7;
const int localHistorySamples = 8;
const int localHistoryDependencyOrigin = 9;

int veiledLocalHistoryRow(int frame) {
#ifdef DIRECT_STATUS_WRITE
    int rows = imageSize(veiledDirectStatus).y;
#else
    int rows = textureSize(veiledDirectStatusTex, 0).y;
#endif
    return rows - int(VEILED_LOCAL_HISTORY_DESCRIPTOR_ROWS) + (frame & 1);
}

bool veiledLocalHistoryView() {
    return veiledOpticalHistoryTargetsReady && taaActiveView() && isEyeInWater == 0
        && !veiledOpticalAnimatedAtlas;
}

ivec3 veiledLocalDependencyOrigin() {
    return cameraPositionInt - ivec3(int(VEILED_REFLECTION_DEPENDENCY_AXIS_MASK) / 2);
}

ivec3 veiledPreviousLocalDependencyOrigin() {
    int row = veiledLocalHistoryRow(frameCounter - 1);
    return ivec3(readLightingStatus(row, localHistoryDependencyOrigin),
        readLightingStatus(row, localHistoryDependencyOrigin + 1),
        readLightingStatus(row, localHistoryDependencyOrigin + 2));
}

bool veiledLocalHistoryMatches(ivec2 extent) {
    if (!veiledLocalHistoryView() || frameCounter <= 0) return false;
    int row = veiledLocalHistoryRow(frameCounter - 1);
    return readLightingStatus(row, localHistoryFrame) == uint(frameCounter - 1)
        && readLightingStatus(row, localHistoryWorld) == uint(veiledLocalHistoryOpticalEpoch)
        && readLightingStatus(row, localHistoryView) == uint(veiledLocalHistoryViewEpoch)
        && readLightingStatus(row, localHistoryView + 1) == uint(VEILED_EXPECTED_RENDERER_ABI)
        && readLightingStatus(row, localHistoryExtent) == uint(extent.x)
        && readLightingStatus(row, localHistoryExtent + 1) == uint(extent.y)
        && readLightingStatus(row, localHistoryMaterial) == lpvMaterialStamp()
        && readLightingStatus(row, localHistorySamples) == uint(DIRECT_LIGHT_SAMPLES);
}

#endif
