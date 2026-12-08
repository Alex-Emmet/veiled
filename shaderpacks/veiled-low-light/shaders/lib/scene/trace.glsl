#ifndef VEILED_TRACE_SCENE_GLSL
#define VEILED_TRACE_SCENE_GLSL

#include "/lib/scene/hit.glsl"

#ifdef VEILED_BLOCK_SHADOWS_ACTIVE
#include "/lib/lpv/direct_status.glsl"
#include "/lib/scene/cell_event.glsl"
#include "/lib/scene/terrain.glsl"
#include "/lib/reflection/hit_color.glsl"
#include "/lib/scene/medium.glsl"
#include "/lib/scene/water.glsl"
#include "/lib/scene/light_levels.glsl"
#endif
#ifdef VEILED_ACTOR_SCENE_ACTIVE
#include "/lib/scene/actors.glsl"
#endif

#ifdef VEILED_BLOCK_SHADOWS_ACTIVE
void veiledTraceCell(ivec3 cell, vec3 origin, vec3 direction, float start, float end, int axes,
        float footprint, float spread, uint expectedMedium, inout int work, out uint data, out uint glass,
        inout VeiledSceneHit result) {
    data = 0u;
    glass = 0u;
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
    uint waterHeight = veiledWaterHeight(data);
    if (waterHeight > 9u) {
        result.status = VEILED_TRACE_UNKNOWN;
        result.distance = start;
        return;
    }
    result.kind = VEILED_SCENE_HIT_TERRAIN;
    bool empty = (data & VEILED_SCENE_EMPTY) != 0u;
    uint medium = VEILED_SCENE_MEDIUM_AIR;
    vec3 localOrigin = origin - vec3(cell);
    vec3 lower, upper;
    if (waterHeight != 0u) {
        veiledWaterBounds(data, lower, upper);
        if (veiledWaterContains(localOrigin + direction * start, lower, upper)) medium = VEILED_SCENE_MEDIUM_WATER;
    }
    if (expectedMedium != VEILED_SCENE_MEDIUM_UNKNOWN && medium != expectedMedium && (waterHeight != 0u || empty)) {
        result.status = VEILED_TRACE_UNKNOWN;
        result.distance = start;
        return;
    }
    result.incidentMedium = expectedMedium == VEILED_SCENE_MEDIUM_UNKNOWN ? medium : expectedMedium;
    result.transmittedMedium = VEILED_SCENE_MEDIUM_UNKNOWN;
    if (waterHeight != 0u) {
        float distance;
        vec3 outward;
        if (!veiledWaterBoundary(data, localOrigin, direction, lower, upper, start, end, distance, outward)) return;
        float facing = dot(direction, outward);
        if (facing == 0.0 || (facing > 0.0) != (medium == VEILED_SCENE_MEDIUM_WATER)) {
            result.status = VEILED_TRACE_UNKNOWN;
            result.distance = start;
            return;
        }
        result.transmittedMedium = medium == VEILED_SCENE_MEDIUM_WATER ? VEILED_SCENE_MEDIUM_AIR : VEILED_SCENE_MEDIUM_WATER;
        result.status = VEILED_TRACE_HIT;
        result.distance = distance;
        result.normal = facing < 0.0 ? outward : -outward;
        result.tangentFrame = vec4(0.0);
        result.kind = VEILED_SCENE_HIT_WATER_INTERFACE;
        result.surfaceId = opticalMaterialId(cell);
        result.lightLevels = veiledSceneLightLevels(data);
        result.cell = cell;
        return;
    }
    if (empty) return;

    uint material = opticalMaterial(cell);
    if (materialShape(material) == OPTICAL_TRANSMITTING_VOLUME && veiledTerrainTranslucentCube(data)) {
        if (result.incidentMedium != VEILED_SCENE_MEDIUM_AIR) {
            result.status = VEILED_TRACE_UNKNOWN;
            result.distance = start;
        } else {
            glass = material;
        }
        return;
    }

    bool tinted;
    int terrain = veiledIntersectTerrain(data, origin - vec3(cell), direction, start, end, axes,
        footprint, spread, true, false, work, result.distance, result.normal, result.tangentFrame, result.uv, result.spriteBounds, tinted);
    if (terrain < 0) {
        result.status = terrain == -2 ? VEILED_TRACE_BUDGET : VEILED_TRACE_UNKNOWN;
        result.distance = start;
    } else if (result.incidentMedium == VEILED_SCENE_MEDIUM_WATER && (terrain == 0 || result.distance > start)) {
        result.status = VEILED_TRACE_UNKNOWN;
        result.distance = start;
    } else if (terrain > 0) {
        result.status = VEILED_TRACE_HIT;
        result.surfaceId = opticalMaterialId(cell);
        result.tint.rgb = tinted ? opticalCellTint(cell) : vec3(1.0);
        result.lightLevels = veiledSceneLightLevels(data);
        result.cell = cell;
    }
}

void veiledScenePathMedium(inout VeiledSceneHit result, vec3 origin, vec3 direction, float start, float end, uint medium,
        vec2 light, float worldHeight, float extinction, vec3 sky) {
    FogResult segment = clearFog();
    veiledSceneMedium(segment, origin, direction, start, end, medium, light, worldHeight, extinction, sky);
    segment.radiance *= result.surfaceTransmission;
    result.medium = composeFog(result.medium, segment);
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
        float footprint, float spread, uint medium, inout int work, inout VeiledSceneHit result) {
    uint data, glass;
    VeiledSceneHit boundary = result;
    veiledTraceCell(cell, origin, direction, start, end, axes, footprint, spread, medium, work, data, glass, boundary);
    if (boundary.status != VEILED_TRACE_CLEAR_SEGMENT
            && (result.status == VEILED_TRACE_CLEAR_SEGMENT || boundary.distance < result.distance
                || (boundary.distance == result.distance && veiledTraceIncomplete(boundary.status)
                    && !veiledTraceIncomplete(result.status)))) result = boundary;
}
#endif

VeiledSceneHit veiledTraceScene(vec3 origin, vec3 direction, float minDistance, float maxDistance,
        float footprint, float spread, uint medium, int translatedActor, vec3 translation,
        inout int workBudget, inout int actorBudget) {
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
    actor = veiledTraceActors(origin, direction, minDistance, maxDistance, footprint, spread,
        false, translatedActor, translation, actorBudget);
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
        uint data, glass;
        veiledTraceCell(cell, opticalOrigin, direction, distance, end, axes,
            footprint, spread, medium, workBudget, data, glass, result);
        if (veiledTraceIncomplete(result.status)) return result;

        medium = result.incidentMedium;
        actor.incidentMedium = medium;
        // Check cells touched at the start and along any grid face the ray follows.
        int companions = i == 0 ? startBoundary : parallel;
        for (int subset = companions; subset != 0; subset = (subset - 1) & companions) {
            int entryAxes = axes & ~subset;
            bool startsBehind = (subset & ~parallel) != 0;
            float companionEnd = startsBehind ? distance : end;
            uint companionMedium = startsBehind ? VEILED_SCENE_MEDIUM_UNKNOWN : medium;
            veiledTraceBoundaryCell(cell - back * cellEventAxes(subset), opticalOrigin, direction,
                distance, companionEnd, entryAxes, footprint, spread, companionMedium, workBudget, result);
        }
        if (veiledTraceIncomplete(result.status)) return result;

        vec2 cellLight = veiledSceneLightLevels(data);
        if (glass == 0u) {
            veiledScenePathMedium(result, origin, direction, distance, result.distance, medium, cellLight, originHeight, extinction, sky);
        } else if (result.distance > distance) {
            // The authored volume filter applies once per crossed glass cell.
            result.surfaceTransmission *= materialTransmission(glass);
        }
        if (result.status == VEILED_TRACE_HIT && result.distance < end) {
            result.lightLevels = max(light, cellLight);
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
                    entry, upper, subset, footprint, spread, medium, workBudget, result);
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
            actor.surfaceTransmission = result.surfaceTransmission;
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

VeiledSceneHit veiledTraceScene(vec3 origin, vec3 direction, float minDistance, float maxDistance,
        float footprint, float spread, uint medium, inout int workBudget, inout int actorBudget) {
    return veiledTraceScene(origin, direction, minDistance, maxDistance, footprint, spread, medium,
        0, vec3(0.0), workBudget, actorBudget);
}

bool veiledSceneAlbedo(VeiledSceneHit hit, float lod, out vec3 albedo) {
#ifdef VEILED_BLOCK_SHADOWS_ACTIVE
    if (hit.kind == VEILED_SCENE_HIT_ACTOR) {
        albedo = hit.tint.rgb;
        return true;
    }
    vec4 color;
    if (veiledReflectionAtlasColor(hit.spriteBounds, hit.uv, lod, color)) {
        albedo = color.rgb * hit.tint.rgb;
        return true;
    }
#endif
    albedo = vec3(0.0);
    return false;
}

#endif
