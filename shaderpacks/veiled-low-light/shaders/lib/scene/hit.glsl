#ifndef VEILED_SCENE_HIT_GLSL
#define VEILED_SCENE_HIT_GLSL

#include "/lib/atmosphere/transfer.glsl"


struct VeiledSceneHit {
    uint status;
    float distance;
    vec3 normal;
    vec2 uv;
    vec4 tint;
    uint material;
    vec2 lightLevels;
    ivec3 cell;
    float emission;
    bool waterInterface;
    FogResult medium;
};

#endif
