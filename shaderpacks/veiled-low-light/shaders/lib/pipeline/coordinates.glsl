#ifndef VEILED_COORDINATES_GLSL
#define VEILED_COORDINATES_GLSL

#include "/lib/atmosphere.glsl"

vec3 playerPointFromView(vec3 positionView) {
    return (gbufferModelViewInverse * vec4(positionView, 1.0)).xyz;
}

vec3 worldDirectionFromView(vec3 directionView) {
    return normalize(mat3(gbufferModelViewInverse) * directionView);
}

vec3 geometricNormal(vec3 dx, vec3 dy, vec3 supplied) {
    vec3 plane = cross(dx, dy);
    float lengthSquared = dot(plane, plane);
    if (lengthSquared <= 1e-18) return supplied;
    return plane * inversesqrt(lengthSquared) * (dot(plane, supplied) < 0.0 ? -1.0 : 1.0);
}

// X/Z relative to the camera-position anchor; Y absolute.
// CloudLayer.offset later supplies wrapped camera X/Z and drift.
vec3 cloudFramePointFromPlayer(vec3 point) {
    return point + vec3(
        0.0,
        float(cameraPositionInt.y) + cameraPositionFract.y,
        0.0
    );
}

vec3 cloudFramePointFromView(vec3 positionView) {
    return cloudFramePointFromPlayer(playerPointFromView(positionView));
}

#endif
