#ifndef VEILED_TRACE_SCENE_GLSL
#define VEILED_TRACE_SCENE_GLSL

#include "/lib/scene/hit.glsl"

#ifdef VEILED_BLOCK_SHADOWS_ACTIVE
#include "/lib/lpv/direct_status.glsl"
#include "/lib/scene/cell_event.glsl"
#include "/lib/scene/terrain.glsl"
#include "/lib/scene/medium.glsl"
#include "/lib/scene/light_levels.glsl"
#endif
#ifdef VEILED_ACTOR_SCENE_ACTIVE
#include "/lib/scene/actors.glsl"
#endif

#ifdef VEILED_BLOCK_SHADOWS_ACTIVE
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
    result.kind = VEILED_SCENE_HIT_TERRAIN;
    if (waterHeight != 0u) {
        if (waterHeight == 9u || direction.y == 0.0) return;
        float surface = float(cell.y) + float(waterHeight) / 9.0;
        float distance = (surface - origin.y) / direction.y;
        if (distance < start || distance > end) return;
        result.status = VEILED_TRACE_HIT;
        result.distance = distance;
        result.normal = vec3(0.0, -sign(direction.y), 0.0);
        result.tangentFrame = vec4(0.0);
        result.kind = VEILED_SCENE_HIT_WATER_INTERFACE;
        result.surfaceId = opticalMaterialId(cell);
        result.lightLevels = veiledSceneLightLevels(data);
        result.cell = cell;
        return;
    }
    if ((data & VEILED_SCENE_EMPTY) != 0u) return;

    bool tinted;
    int terrain = veiledIntersectTerrain(data, origin - vec3(cell), direction, start, end, axes,
        footprint, spread, true, work, result.distance, result.normal, result.tangentFrame, result.uv, tinted);
    if (terrain < 0) {
        result.status = terrain == -2 ? VEILED_TRACE_BUDGET : VEILED_TRACE_UNKNOWN;
        result.distance = start;
    } else if (terrain > 0) {
        result.status = VEILED_TRACE_HIT;
        result.surfaceId = opticalMaterialId(cell);
        result.tint.rgb = tinted ? opticalCellTint(cell) : vec3(1.0);
        result.lightLevels = veiledSceneLightLevels(data);
        result.cell = cell;
    }
}

bool veiledTraceIncomplete(uint status) {
    return status == VEILED_TRACE_UNKNOWN || status == VEILED_TRACE_BUDGET;
}

vec3 veiledBoundaryTimes(ivec3 cell, ivec3 steps, vec3 origin, vec3 direction, float minimum) {
    vec3 edge = vec3(cell) + vec3(greaterThan(steps, ivec3(0)));
    vec3 times = ((edge - origin) * vec3(steps)) / max(abs(direction), vec3(1e-30));
    return mix(max(times, vec3(minimum)), vec3(1e30), equal(steps, ivec3(0)));
}

void veiledTraceBoundaryCell(ivec3 cell, vec3 origin, vec3 direction, float start, float end, int axes,
        float footprint, float spread, inout int work, inout VeiledSceneHit result) {
    uint data;
    VeiledSceneHit boundary = result;
    veiledTraceCell(cell, origin, direction, start, end, axes, footprint, spread, work, data, boundary);
    if (boundary.status != VEILED_TRACE_CLEAR_SEGMENT
            && (result.status == VEILED_TRACE_CLEAR_SEGMENT || boundary.distance < result.distance
                || (boundary.distance == result.distance && veiledTraceIncomplete(boundary.status)
                    && !veiledTraceIncomplete(result.status)))) result = boundary;
}
#endif

// CLEAR_SEGMENT covers both terrain and active actors from minDistance through maxDistance.
VeiledSceneHit veiledTraceScene(vec3 origin, vec3 direction, float minDistance, float maxDistance,
        float footprint, float spread, inout int workBudget, inout int actorBudget) {
    VeiledSceneHit result = veiledEmptySceneHit(VEILED_TRACE_UNKNOWN, minDistance);
#ifdef VEILED_BLOCK_SHADOWS_ACTIVE
    if (!opticalBaselineDescriptorMatches() || !(minDistance >= 0.0 && maxDistance >= minDistance)
            || isinf(maxDistance) || any(isnan(origin)) || any(isinf(origin))
            || any(isnan(direction)) || any(isinf(direction))) return result;
    vec3 opticalOrigin = lpvPosition(origin);
    vec3 start = opticalOrigin + direction * minDistance;
    if (any(isnan(start)) || any(lessThan(start, vec3(0.0))) || any(greaterThan(start, vec3(lpvSize)))) return result;

    VeiledSceneHit actor = result;
    actor.status = VEILED_TRACE_CLEAR_SEGMENT;
    actor.distance = maxDistance;
#ifdef VEILED_ACTOR_SCENE_ACTIVE
    if (!veiledTraceSceneReady) return result;
    actor = veiledTraceActors(origin, direction, minDistance, maxDistance, footprint, spread, actorBudget);
#endif
    float terrainEnd = actor.distance;
    if (!(terrainEnd >= minDistance && terrainEnd <= maxDistance)
            || (actor.status == VEILED_TRACE_CLEAR_SEGMENT && terrainEnd != maxDistance)) return result;

    ivec3 steps = ivec3(sign(direction));
    ivec3 cell = ivec3(floor(start));
    bvec3 inactive = equal(steps, ivec3(0));
    int moving = cellEventMask(not(inactive));
    int startBoundary = cellEventMask(equal(start, vec3(cell)));
    int parallel = startBoundary & ~moving;
    int axes = startBoundary & moving;
    cell -= cellEventAxes(axes) * ivec3(lessThan(steps, ivec3(0)));
    ivec3 back = ivec3(inactive) + steps;
    vec3 next = veiledBoundaryTimes(cell, steps, opticalOrigin, direction, minDistance);
    float distance = minDistance;
    vec2 light = vec2(0.0);
    float extinction = 0.0;
#ifdef VEILED_FOG
    extinction = fogExtinction();
#endif
    float originHeight = float(cameraPositionInt.y) + cameraPositionFract.y + origin.y;
    vec3 sky = 0.12 * skyIrradiance();
    for (int i = 0; i < LPV_SIZE * 3 + 3; i++) {
        float crossing = cellEventTime(next);
        float end = min(crossing, terrainEnd);
        uint data;
        veiledTraceCell(cell, opticalOrigin, direction, distance, end, axes,
            footprint, spread, workBudget, data, result);
        if (veiledTraceIncomplete(result.status)) return result;

        // Check cells touched at the start and along any grid face the ray follows.
        int companions = i == 0 ? startBoundary : parallel;
        for (int subset = companions; subset != 0; subset = (subset - 1) & companions) {
            int entryAxes = axes & ~subset;
            float companionEnd = (subset & ~parallel) != 0 ? distance : end;
            veiledTraceBoundaryCell(cell - back * cellEventAxes(subset), opticalOrigin, direction,
                distance, companionEnd, entryAxes, footprint, spread, workBudget, result);
        }
        if (veiledTraceIncomplete(result.status)) return result;

        uint waterHeight = (data >> VEILED_SCENE_WATER_HEIGHT_SHIFT) & VEILED_SCENE_WATER_HEIGHT_MASK;
        vec2 cellLight = veiledSceneLightLevels(data);
        if (!veiledIntegrateKnownCellMedium(result.medium, opticalOrigin, direction, cell, distance, result.distance,
                waterHeight, cellLight, originHeight, extinction, sky)) {
            result.status = VEILED_TRACE_UNKNOWN;
            result.distance = distance;
            return result;
        }
        if (result.status == VEILED_TRACE_HIT && result.distance < end) {
            result.lightLevels = max(result.lightLevels, max(light, cellLight));
            return result;
        }

        axes = cellEventMask(equal(next, vec3(crossing)));
        int candidates = cellEventCandidates(next, crossing) & moving;
        float upper = min(cellEventUpperTime(crossing), terrainEnd);
        for (int subset = candidates; subset != 0; subset = (subset - 1) & candidates) {
            if (subset == axes && candidates == axes && crossing < terrainEnd) continue;
            ivec3 crossed = cellEventAxes(subset);
            float entryTime = max(crossed.x != 0 ? next.x : 0.0,
                max(crossed.y != 0 ? next.y : 0.0, crossed.z != 0 ? next.z : 0.0));
            // Check a possible endpoint contact even when the rounded crossing lands beyond it.
            if (cellEventLowerTime(entryTime) > upper) continue;
            float entry = min(entryTime, upper);

            int side = parallel;
            for (;;) {
                veiledTraceBoundaryCell(cell + steps * crossed - cellEventAxes(side), opticalOrigin, direction,
                    entry, upper, subset, footprint, spread, workBudget, result);
                if (side == 0) break;
                side = (side - 1) & parallel;
            }
        }
        if (veiledTraceIncomplete(result.status)) return result;
        if (result.status == VEILED_TRACE_HIT && result.distance <= crossing) {
            if (result.distance < actor.distance || actor.status == VEILED_TRACE_CLEAR_SEGMENT) {
                result.lightLevels = max(result.lightLevels, cellLight);
                return result;
            }
        }
        if (crossing >= terrainEnd) {
            actor.medium = result.medium;
            return actor;
        }

        light = cellLight;
        distance = crossing;
        ivec3 crossed = cellEventAxes(axes);
        cell += steps * crossed;
        next = veiledBoundaryTimes(cell, steps, opticalOrigin, direction, minDistance);
    }
    result.status = VEILED_TRACE_BUDGET;
#endif
    return result;
}

vec3 veiledSceneAlbedo(VeiledSceneHit hit, float lod) {
#ifdef VEILED_BLOCK_SHADOWS_ACTIVE
    if (hit.kind == VEILED_SCENE_HIT_ACTOR) return hit.tint.rgb;
    return textureLod(veiledBlockAtlas, hit.uv, lod).rgb * hit.tint.rgb;
#else
    return vec3(0.0);
#endif
}

#endif
