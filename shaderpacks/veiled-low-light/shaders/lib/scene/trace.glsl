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
#endif

VeiledSceneHit veiledTraceScene(vec3 origin, vec3 direction, float minDistance, float maxDistance,
        float footprint, float spread, uint medium, int translatedActor, vec3 translation,
        inout int workBudget, inout int actorBudget) {
    VeiledSceneHit result = veiledEmptySceneHit(VEILED_TRACE_UNKNOWN, minDistance);
#ifdef VEILED_BLOCK_SHADOWS_ACTIVE
    if (!opticalBaselineDescriptorMatches() || minDistance > maxDistance) return result;
    VeiledSceneHit actor = result;
    actor.status = VEILED_TRACE_CLEAR_SEGMENT;
    actor.distance = maxDistance;
#ifdef VEILED_ACTOR_SCENE_ACTIVE
    if (!veiledTraceSceneReady) return result;
    actor = veiledTraceActors(origin, direction, minDistance, maxDistance, footprint, spread,
        false, translatedActor, translation, actorBudget);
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
        uint data, glass;
        veiledTraceCell(cell, opticalOrigin, direction, distance, end, axes,
            footprint, spread, medium, workBudget, data, glass, result);
        if (result.status == VEILED_TRACE_UNKNOWN || result.status == VEILED_TRACE_BUDGET) return result;

        medium = result.incidentMedium;
        actor.incidentMedium = medium;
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

        if (crossing > maxDistance) {
            if (result.status == VEILED_TRACE_HIT && actor.status == VEILED_TRACE_CLEAR_SEGMENT) return result;
            actor.medium = result.medium;
            actor.surfaceTransmission = result.surfaceTransmission;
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
                footprint, spread, medium, workBudget, data, glass, boundary);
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
            actor.surfaceTransmission = result.surfaceTransmission;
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
