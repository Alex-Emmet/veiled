#ifndef VEILED_SCENE_EXTERIOR_GLSL
#define VEILED_SCENE_EXTERIOR_GLSL

#include "/lib/scene/trace.glsl"
#include "/lib/atmosphere/environment_ray.glsl"

#if defined(VEILED_BLOCK_SHADOWS_ACTIVE) && defined(VEILED_ACTOR_SCENE_ACTIVE)
uniform ivec4 veiledSceneExterior;

float veiledExteriorEntry(vec3 origin, vec3 direction, float minDistance, float maxDistance) {
    if (veiledSceneExterior.w == int(VEILED_SCENE_EXTERIOR_UNAVAILABLE) || !veiledSceneIncludesActors
            || !hasSkylight || direction.y <= 0.0 || any(isnan(origin)) || any(isinf(origin))
            || any(isnan(direction)) || any(isinf(direction))) return 0.0;

    vec3 columnOrigin = vec3(veiledSceneExterior.xyz - cameraPositionInt) - cameraPositionFract;
    float inset = float(VEILED_SCENE_EXTERIOR_INSET);
    float entry = max(minDistance + 0.001, (columnOrigin.y + inset + 0.5 - origin.y) / direction.y);
    if (!(entry <= maxDistance)) return 0.0;

    float aboveBuild = veiledOpticalWorldHeight.y + 1.0 + inset - float(cameraPositionInt.y) - cameraPositionFract.y;
    float top = max(entry, (aboveBuild - origin.y) / direction.y);
    if (isinf(top) || isnan(top)) return 0.0;

    // Both endpoints must stay inside the live air column, including the margin for adjacent models.
    vec2 start = (origin - columnOrigin).xz + direction.xz * entry;
    vec2 end = (origin - columnOrigin).xz + direction.xz * top;
    vec2 lower = vec2(inset + 0.01);
    vec2 upper = vec2(float(VEILED_SCENE_TILE_SIZE) - inset - 0.01);
    if (any(lessThanEqual(min(start, end), lower)) || any(greaterThanEqual(max(start, end), upper))) return 0.0;
    if (!veiledAirPrefixCloudClear(origin, direction, entry)) return 0.0;
    return entry;
}
#endif

VeiledSceneHit veiledTraceEnvironment(vec3 origin, vec3 direction, float minDistance, float maxDistance,
        float footprint, float spread, uint medium, inout int work, inout int actorWork) {
#if defined(VEILED_BLOCK_SHADOWS_ACTIVE) && defined(VEILED_ACTOR_SCENE_ACTIVE)
    float entry = veiledExteriorEntry(origin, direction, minDistance, maxDistance);
    float traceEnd = entry > 0.0 ? entry : maxDistance;
    VeiledSceneHit prefix = veiledTraceScene(origin, direction, minDistance, traceEnd, footprint, spread, medium, work, actorWork);
    if (entry <= 0.0 || prefix.status != VEILED_TRACE_CLEAR_SEGMENT) return prefix;
    if (prefix.incidentMedium != VEILED_SCENE_MEDIUM_AIR) {
        prefix.status = VEILED_TRACE_UNKNOWN;
        return prefix;
    }

    VeiledSceneHit tail = veiledTraceActors(origin, direction, entry, 1e29,
        footprint, spread, false, actorWork);
    if (tail.status == VEILED_TRACE_CLEAR_SEGMENT) {
        prefix.status = VEILED_TRACE_ENVIRONMENT_ESCAPE;
        prefix.exteriorRevision = uint(veiledSceneExterior.w);
    } else if (tail.status == VEILED_TRACE_HIT && tail.distance <= maxDistance) {
        // A captured actor inside the finite range keeps its hit; the certified sky-lit air owns entry to hit.
        float airExtinction = 0.0;
#ifdef VEILED_FOG
        airExtinction = fogExtinction();
#endif
        tail.medium = prefix.medium;
        tail.surfaceTransmission = prefix.surfaceTransmission;
        float worldHeight = float(cameraPositionInt.y) + cameraPositionFract.y + origin.y;
        vec3 sky = 0.12 * skyIrradiance();
        // Captured cells supply block light inside the volume; the proven column beyond it is sky-lit air.
        int steps = clamp(int(ceil(tail.distance - entry)), 1, 32);
        float step = (tail.distance - entry) / float(steps);
        for (int i = 0; i < steps; i++) {
            float start = entry + float(i) * step;
            ivec3 cell = ivec3(floor(lpvPosition(origin + direction * (start + 0.5 * step))));
            vec2 light = opticalCellKnown(cell) ? veiledSceneLightLevels(opticalSceneCell(cell)) : vec2(0.0, 1.0);
            veiledScenePathMedium(tail, origin, direction, start, start + step, VEILED_SCENE_MEDIUM_AIR, light,
                worldHeight, airExtinction, sky);
        }
        tail.incidentMedium = VEILED_SCENE_MEDIUM_AIR;
        return tail;
    } else {
        prefix.status = tail.status == VEILED_TRACE_BUDGET ? VEILED_TRACE_BUDGET : VEILED_TRACE_UNKNOWN;
    }
    return prefix;
#else
    return veiledTraceScene(origin, direction, minDistance, maxDistance, footprint, spread, medium, work, actorWork);
#endif
}

#endif
