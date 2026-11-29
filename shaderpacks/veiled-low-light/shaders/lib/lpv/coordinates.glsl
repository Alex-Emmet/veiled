#ifndef VEILED_LPV_COORDINATES_GLSL
#define VEILED_LPV_COORDINATES_GLSL

#ifndef VEILED_ATMOSPHERE_GLSL
uniform ivec3 cameraPositionInt;
uniform vec3 cameraPositionFract;
#endif
const ivec3 lpvSize = ivec3(LPV_SIZE);

vec3 lpvPosition(vec3 relativeWorld) {
    return relativeWorld + cameraPositionFract + vec3(lpvSize / 2);
}

vec3 playerFromLpv(vec3 position) {
    return position - cameraPositionFract - vec3(lpvSize / 2);
}

const float lightReceiverOffset = 0.045;

bool lpvInside(ivec3 cell) {
    return all(greaterThanEqual(cell, ivec3(0))) && all(lessThan(cell, lpvSize));
}

const ivec3 lpvNeighbors[6] = ivec3[6](
    ivec3(1, 0, 0), ivec3(-1, 0, 0), ivec3(0, 1, 0), ivec3(0, -1, 0),
    ivec3(0, 0, 1), ivec3(0, 0, -1)
);

#endif
