#ifndef VEILED_TRACE_SCENE_GLSL
#define VEILED_TRACE_SCENE_GLSL

#include "/lib/scene/hit.glsl"

#ifdef VEILED_BLOCK_SHADOWS_ACTIVE
#include "/lib/lpv/direct_status.glsl"
#include "/lib/scene/cell_event.glsl"
#include "/lib/scene/terrain.glsl"
#include "/lib/scene/medium.glsl"
#endif
#ifdef VEILED_ACTOR_SCENE_ACTIVE
#include "/lib/scene/actors.glsl"
#endif

#ifdef VEILED_BLOCK_SHADOWS_ACTIVE
vec2 veiledTraceCellLight(uint data) {
    return vec2((data >> VEILED_SCENE_BLOCK_LIGHT_SHIFT) & 15u,
        (data >> VEILED_SCENE_SKY_LIGHT_SHIFT) & 15u) / 15.0;
}

void veiledTraceCell(ivec3 cell, vec3 origin, vec3 direction, float start, float end, int axes,
        float footprint, float spread, inout int work, out uint data, inout VeiledSceneHit result) {
    data = 0u;
    result.distance = start;
    if (work <= 0) {
        result.status = VEILED_TRACE_BUDGET;
        return;
    }
    --work;
    if (!opticalCellKnown(cell)) {
        result.status = VEILED_TRACE_UNKNOWN;
        return;
    }

    data = opticalSceneCell(cell);
    result.status = VEILED_TRACE_CLEAR_SEGMENT;
    result.distance = end;
    uint waterHeight = (data >> VEILED_SCENE_WATER_HEIGHT_SHIFT) & VEILED_SCENE_WATER_HEIGHT_MASK;
    result.waterInterface = false;
    if (waterHeight != 0u) {
        if (waterHeight == 9u || direction.y == 0.0) return;
        float surface = float(cell.y) + float(waterHeight) / 9.0;
        float distance = (surface - origin.y) / direction.y;
        if (distance < start || distance > end) return;
        result.status = VEILED_TRACE_HIT;
        result.distance = distance;
        result.normal = vec3(0.0, -sign(direction.y), 0.0);
        result.material = opticalMaterialId(cell);
        result.lightLevels = veiledTraceCellLight(data);
        result.cell = cell;
        result.waterInterface = true;
        return;
    }
    if ((data & VEILED_SCENE_EMPTY) != 0u) return;

    bool tinted;
    int terrain = veiledIntersectTerrain(data, origin - vec3(cell), direction, start, end, axes,
        footprint, spread, work, result.distance, result.normal, result.uv, tinted);
    if (terrain < 0) {
        result.status = terrain == -2 ? VEILED_TRACE_BUDGET : VEILED_TRACE_UNKNOWN;
        result.distance = start;
    } else if (terrain > 0) {
        result.status = VEILED_TRACE_HIT;
        result.material = opticalMaterialId(cell);
        if (tinted) {
            uint color = texelFetch(veiledOpticalBaselineTex, opticalTextureCell(cell), 0).g;
            result.tint.rgb = vec3((uvec3(color) >> uvec3(16u, 8u, 0u)) & 255u) / 255.0;
        } else {
            result.tint.rgb = vec3(1.0);
        }
        result.lightLevels = veiledTraceCellLight(data);
        result.cell = cell;
    }
}
#endif

VeiledSceneHit veiledTraceScene(vec3 origin, vec3 direction, float minDistance, float maxDistance,
        float footprint, float spread, inout int workBudget, inout int actorBudget) {
    VeiledSceneHit result = VeiledSceneHit(VEILED_TRACE_UNKNOWN, minDistance, vec3(0.0), vec2(0.0),
        vec4(1.0), 0u, vec2(0.0), ivec3(0), 0.0, false, clearFog());
#ifdef VEILED_BLOCK_SHADOWS_ACTIVE
    if (!opticalBaselineDescriptorMatches() || minDistance > maxDistance) return result;
    VeiledSceneHit actor = result;
    actor.status = VEILED_TRACE_CLEAR_SEGMENT;
    actor.distance = maxDistance;
#ifdef VEILED_ACTOR_SCENE_ACTIVE
    if (!veiledTraceSceneReady) return result;
    actor = veiledTraceActors(origin, direction, minDistance, maxDistance, footprint, spread, actorBudget);
#endif
    maxDistance = actor.distance;

    vec3 opticalOrigin = lpvPosition(origin);
    vec3 start = opticalOrigin + direction * minDistance;
    ivec3 steps = ivec3(sign(direction));
    ivec3 cell = ivec3(floor(start));
    bvec3 onBoundary = equal(start, vec3(cell));
    int axes = cellEventMask(notEqual(steps, ivec3(0))) & cellEventMask(onBoundary);
    cell -= cellEventAxes(axes) * ivec3(lessThan(steps, ivec3(0)));
    bvec3 inactive = equal(steps, ivec3(0));
    vec3 stride = 1.0 / max(abs(direction), vec3(1e-30));
    vec3 edge = vec3(cell) + vec3(greaterThan(steps, ivec3(0)));
    vec3 next = mix(abs(edge - start) * stride, vec3(1e30), inactive);
    float distance = minDistance;
    vec2 light = vec2(0.0);
    float extinction = 0.0;
#ifdef VEILED_FOG
    extinction = fogExtinction();
#endif
    float originHeight = float(cameraPositionInt.y) + cameraPositionFract.y + origin.y;
    vec3 sky = 0.12 * skyIrradiance();
    for (int i = 0; i < LPV_SIZE * 3 + 3; i++) {
        float eventTime = cellEventTime(next);
        float crossing = minDistance + eventTime;
        float end = min(crossing, maxDistance);
        uint data;
        veiledTraceCell(cell, opticalOrigin, direction, distance, end, axes,
            footprint, spread, workBudget, data, result);
        if (result.status == VEILED_TRACE_UNKNOWN || result.status == VEILED_TRACE_BUDGET) return result;

        uint waterHeight = (data >> VEILED_SCENE_WATER_HEIGHT_SHIFT) & VEILED_SCENE_WATER_HEIGHT_MASK;
        vec2 cellLight = veiledTraceCellLight(data);
        veiledSceneMedium(result.medium, opticalOrigin, direction, cell, distance, result.distance,
            waterHeight, cellLight, originHeight, extinction, sky);
        if (result.status == VEILED_TRACE_HIT && result.distance < end) {
            result.lightLevels = max(light, cellLight);
            return result;
        }

        if (crossing > maxDistance) {
            if (result.status == VEILED_TRACE_HIT && actor.status == VEILED_TRACE_CLEAR_SEGMENT) return result;
            actor.medium = result.medium;
            return actor;
        }

        axes = cellEventMask(equal(next, vec3(eventTime)));
        int candidates = cellEventCandidates(next, eventTime);
        float upper = min(minDistance + cellEventUpperTime(eventTime), maxDistance);
        for (int subset = candidates; subset != 0; subset = (subset - 1) & candidates) {
            if (subset == axes && candidates == axes && crossing < maxDistance) continue;
            ivec3 crossed = cellEventAxes(subset);
            float entry = minDistance + max(crossed.x != 0 ? next.x : 0.0,
                max(crossed.y != 0 ? next.y : 0.0, crossed.z != 0 ? next.z : 0.0));
            if (entry > upper) continue;

            VeiledSceneHit boundary = result;
            veiledTraceCell(cell + steps * crossed, opticalOrigin, direction, entry, upper, subset,
                footprint, spread, workBudget, data, boundary);
            bool incomplete = boundary.status == VEILED_TRACE_UNKNOWN || boundary.status == VEILED_TRACE_BUDGET;
            if (boundary.status != VEILED_TRACE_CLEAR_SEGMENT
                    && (result.status == VEILED_TRACE_CLEAR_SEGMENT || boundary.distance < result.distance
                        || (incomplete && boundary.distance == result.distance))) result = boundary;
        }
        if (result.status == VEILED_TRACE_UNKNOWN || result.status == VEILED_TRACE_BUDGET) return result;
        if (result.status == VEILED_TRACE_HIT && result.distance <= crossing) {
            if (result.distance < actor.distance || actor.status == VEILED_TRACE_CLEAR_SEGMENT) {
                result.lightLevels = max(result.lightLevels, cellLight);
                return result;
            }
        }
        if (crossing >= maxDistance) {
            actor.medium = result.medium;
            return actor;
        }

        light = cellLight;
        distance = crossing;
        ivec3 crossed = cellEventAxes(axes);
        cell += steps * crossed;
        next += stride * vec3(crossed);
    }
    result.status = VEILED_TRACE_BUDGET;
#endif
    return result;
}

vec3 veiledSceneAlbedo(VeiledSceneHit hit, float lod) {
#ifdef VEILED_BLOCK_SHADOWS_ACTIVE
#ifdef VEILED_ACTOR_SCENE_ACTIVE
    if (veiledIsActorMaterial(hit.material)) return hit.tint.rgb;
#endif
    return textureLod(veiledBlockAtlas, hit.uv, lod).rgb * hit.tint.rgb;
#else
    return vec3(0.0);
#endif
}

#endif
