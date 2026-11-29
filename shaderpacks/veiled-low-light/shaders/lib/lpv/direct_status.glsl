#ifndef VEILED_LPV_DIRECT_STATUS_GLSL
#define VEILED_LPV_DIRECT_STATUS_GLSL

#include "/lib/lpv/resources.glsl"
#include "/lib/lpv/coordinates.glsl"

uniform usampler3D veiledOpticalBaselineTex;
uniform uvec4 veiledOpticalBaselineIdentity;
uniform uvec4 veiledOpticalBaselineOrigin;
uniform usampler3D veiledOpticalValidityTex;

const int directFlags = 0;
const int directSeedMaximum = 1;
const int directResidualMaximum = 2;
const int directStreak = 3;
const int directFrame = 4;
const int directWorldLow = 5;
const int directWorldHigh = 6;
const int directOriginX = 7;
const int directOriginY = 8;
const int directOriginZ = 9;
const int directMaterialStamp = 10;
const int directSourceFlags = 11;

const uint directMissingBaseline = 1u;
const uint directUnsupportedTopology = 2u;
const uint directSourceOverflow = 4u;
const uint directIncompleteRay = 8u;
const uint directInvalidNumeric = 16u;
const uint directUnconverged = 32u;
const uint directReadyFrames = 3u;

bool opticalBaselineDescriptorMatches() {
    return lpvMatches(veiledOpticalBaselineIdentity, veiledOpticalBaselineOrigin, frameCounter)
        && all(equal(ivec3(veiledOpticalBaselineOrigin.xyz), cameraPositionInt));
}

bool opticalCellKnown(ivec3 cell) {
    return lpvInside(cell) && texelFetch(veiledOpticalValidityTex, cell, 0).r != 0u;
}

#ifdef DIRECT_STATUS_WRITE
layout(r32ui) uniform uimage2D veiledDirectStatus;

void flagDirectStatus(uint flags) {
    imageAtomicOr(veiledDirectStatus, ivec2(directFlags, 0), flags);
}
#endif

#ifdef DIRECT_SOURCE_VALIDATION
void flagDirectSourceStatus(uint flags) {
    imageAtomicOr(veiledDirectStatus, ivec2(directSourceFlags, 0), flags);
}
#endif

#ifdef DIRECT_STATUS_WRITE
uint readDirectStatus(int field) {
    return imageLoad(veiledDirectStatus, ivec2(field, 0)).r;
}

#ifdef DIRECT_STATUS_PUBLISH
void writeDirectStatus(int field, uint value) {
    imageStore(veiledDirectStatus, ivec2(field, 0), uvec4(value));
}
#endif
#else
uniform usampler2D veiledDirectStatusTex;

uint readDirectStatus(int field) {
    return texelFetch(veiledDirectStatusTex, ivec2(field, 0), 0).r;
}
#endif

bool directPublicationMatches(int frame) {
    return frame >= 0 && readDirectStatus(directFrame) == uint(frame)
        && readDirectStatus(directMaterialStamp) == lpvMaterialStamp()
        && readDirectStatus(directWorldLow) == uint(veiledRenderEpoch.x)
        && readDirectStatus(directWorldHigh) == uint(veiledRenderEpoch.y);
}

ivec3 directPublicationOrigin() {
    return ivec3(readDirectStatus(directOriginX), readDirectStatus(directOriginY),
        readDirectStatus(directOriginZ));
}

bool currentDirectSolveIsComplete() {
    return opticalBaselineDescriptorMatches() && readDirectStatus(directFlags) == 0u
        && directPublicationMatches(frameCounter) && all(equal(directPublicationOrigin(), cameraPositionInt))
        && readDirectStatus(directStreak) >= directReadyFrames;
}

#endif
