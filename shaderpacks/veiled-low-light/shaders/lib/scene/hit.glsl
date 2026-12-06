#ifndef VEILED_SCENE_HIT_GLSL
#define VEILED_SCENE_HIT_GLSL

#include "/lib/atmosphere/transfer.glsl"


struct VeiledSceneHit {
    uint status;
    float distance;
    vec3 normal;
    vec4 tangentFrame;
    vec2 uv;
    vec4 spriteBounds;
    vec4 tint;
    uint kind;
    uint surfaceId;
    int controlSlot;
    uint sourceKey;
    uint appearanceRevision;
    ivec3 rigidActorHit;
    uint incidentMedium;
    uint transmittedMedium;
    vec2 lightLevels;
    ivec3 cell;
    float emission;
    FogResult medium;
    vec3 surfaceTransmission;
    uint exteriorRevision;
};

VeiledSceneHit veiledEmptySceneHit(uint status, float distance) {
    return VeiledSceneHit(status, distance, vec3(0.0), vec4(0.0), vec2(0.0), vec4(0.0), vec4(1.0), VEILED_SCENE_HIT_TERRAIN,
        0u, -1, 0u, 0u, ivec3(0), VEILED_SCENE_MEDIUM_UNKNOWN, VEILED_SCENE_MEDIUM_UNKNOWN,
        vec2(0.0), ivec3(0), 0.0, clearFog(), vec3(1.0), VEILED_SCENE_EXTERIOR_UNAVAILABLE);
}

#endif
