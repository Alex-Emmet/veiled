#ifndef VEILED_SCENE_HIT_GLSL
#define VEILED_SCENE_HIT_GLSL

#include "/lib/atmosphere/transfer.glsl"

const int VEILED_TRACE_MISS = 0;
const int VEILED_TRACE_HIT = 1;
const int VEILED_TRACE_INCOMPLETE = 2;

struct VeiledSceneHit {
    int status;
    float distance;
    vec3 normal;
    vec2 uv;
    vec4 tint;
    uint material;
    vec2 lightLevels;
    ivec3 cell;
    FogResult medium;
};

#endif
