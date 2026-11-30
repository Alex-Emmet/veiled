#ifndef VEILED_TRACE_SCENE_GLSL
#define VEILED_TRACE_SCENE_GLSL

#include "/lib/scene/hit.glsl"

#ifdef VEILED_BLOCK_SHADOWS_ACTIVE
#include "/lib/lpv/direct_status.glsl"
#include "/lib/scene/terrain.glsl"
#include "/lib/scene/actors.glsl"
#include "/lib/scene/medium.glsl"

#endif

VeiledSceneHit veiledTraceScene(vec3 origin, vec3 direction, float minDistance, float maxDistance,
        float footprint, float spread, inout int workBudget, inout int actorBudget) {
    VeiledSceneHit result = VeiledSceneHit(VEILED_TRACE_INCOMPLETE, 0.0, vec3(0.0), vec2(0.0),
        vec4(1.0), 0u, vec2(0.0), ivec3(0), clearFog());
#ifdef VEILED_BLOCK_SHADOWS_ACTIVE
    if (!veiledTraceSceneReady || !opticalBaselineDescriptorMatches() || minDistance >= maxDistance) return result;
    VeiledSceneHit actor = veiledTraceActors(origin, direction, minDistance, maxDistance, actorBudget);
    maxDistance = actor.distance;
    if (maxDistance <= minDistance) return actor;

    vec3 opticalOrigin = lpvPosition(origin);
    vec3 start = opticalOrigin + direction * minDistance;
    ivec3 cell = ivec3(floor(start));
    ivec3 steps = ivec3(sign(direction));
    vec3 stride = 1.0 / max(abs(direction), vec3(1e-7));
    vec3 edge = vec3(cell) + vec3(greaterThan(steps, ivec3(0)));
    vec3 next = mix(abs(edge - start) * stride, vec3(1e10), equal(steps, ivec3(0)));
    int axis = -1;
    float distance = minDistance;
    vec2 light = vec2(0.0);
    float extinction = 0.0;
#ifdef VEILED_FOG
    extinction = fogExtinction();
#endif
    float originHeight = float(cameraPositionInt.y) + cameraPositionFract.y + origin.y;
    vec3 sky = 0.12 * skyIrradiance();
    for (int i = 0; i < LPV_SIZE * 3 + 3; i++) {
        if (workBudget <= 0 || !opticalCellKnown(cell)) return result;
        workBudget--;
        uint data = opticalSceneCell(cell);
        float crossing = minDistance + min(next.x, min(next.y, next.z));
        float end = min(crossing, maxDistance);
        uint waterHeight = (data >> VEILED_SCENE_WATER_HEIGHT_SHIFT) & VEILED_SCENE_WATER_HEIGHT_MASK;
        int terrain = 0;
        float hitDistance = end;
        vec3 normal;
        vec2 uv;
        if ((data & VEILED_SCENE_EMPTY) == 0u && waterHeight == 0u) {
            terrain = veiledIntersectTerrain(data, opticalOrigin - vec3(cell), direction, distance, end,
                axis, footprint, spread, workBudget, hitDistance, normal, uv);
            if (terrain < 0) return result;
        }

        vec2 cellLight = vec2((data >> VEILED_SCENE_BLOCK_LIGHT_SHIFT) & 15u,
            (data >> VEILED_SCENE_SKY_LIGHT_SHIFT) & 15u) / 15.0;
        veiledSceneMedium(result.medium, opticalOrigin, direction, cell, distance, hitDistance,
            waterHeight, cellLight, originHeight, extinction, sky);
        if (terrain > 0) {
            return VeiledSceneHit(VEILED_TRACE_HIT, hitDistance, normal, uv, vec4(1.0), opticalMaterialId(cell),
                max(light, cellLight), cell, result.medium);
        }
        light = cellLight;
        if (crossing > maxDistance) {
            actor.medium = result.medium;
            return actor;
        }
        distance = crossing;
        bvec3 tied = lessThanEqual(next, vec3(crossing - minDistance + 1e-6));
        if (int(tied.x) + int(tied.y) + int(tied.z) != 1) return result;
        axis = tied.x ? 0 : tied.y ? 1 : 2;
        cell[axis] += steps[axis];
        next[axis] += stride[axis];
    }
#endif
    return result;
}

vec3 veiledSceneAlbedo(VeiledSceneHit hit, float lod) {
#ifdef VEILED_BLOCK_SHADOWS_ACTIVE
    if (hit.material == VEILED_SCENE_ACTOR_MATERIAL) return hit.tint.rgb;
    return textureLod(veiledBlockAtlas, hit.uv, lod).rgb * hit.tint.rgb;
#else
    return vec3(0.0);
#endif
}

#endif
