#ifndef VEILED_LPV_COORDINATES_GLSL
#define VEILED_LPV_COORDINATES_GLSL

#include "/lib/lpv/generated_support.glsl"
#include "/lib/pipeline/camera_position.glsl"

const ivec3 lpvSize = ivec3(LPV_SIZE);

vec3 lpvPosition(vec3 relativeWorld) {
    return relativeWorld + cameraPositionFract + vec3(lpvSize / 2);
}

vec3 playerFromLpv(vec3 position) {
    return position - cameraPositionFract - vec3(lpvSize / 2);
}

bool lpvInside(ivec3 cell) {
    return all(greaterThanEqual(cell, ivec3(0))) && all(lessThan(cell, lpvSize));
}

const ivec3 lpvNeighbors[6] = ivec3[6](
    ivec3(1, 0, 0), ivec3(-1, 0, 0), ivec3(0, 1, 0), ivec3(0, -1, 0),
    ivec3(0, 0, 1), ivec3(0, 0, -1)
);

#endif
