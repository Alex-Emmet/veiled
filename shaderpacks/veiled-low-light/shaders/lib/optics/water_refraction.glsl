#ifndef VEILED_WATER_REFRACTION_GLSL
#define VEILED_WATER_REFRACTION_GLSL

#include "/lib/depthRay.glsl"
#include "/lib/optics/water_coverage.glsl"
#include "/lib/optics/water_interface.glsl"
#include "/lib/scene/exterior.glsl"

uniform sampler2D veiledOpaqueSnapshotTex;

const float waterRayLimit = 8.0;
const float waterRayStart = 0.02;
const int waterSearchSteps = 24;
const float waterSearchInterval = (waterRayLimit - waterRayStart) / float(waterSearchSteps);
const float waterDepthMatch = 0.08;
const uint waterDepthUnknown = 0u;
const uint waterDepthOutside = 1u;
const uint waterDepthSky = 2u;
const uint waterDepthOpaque = 3u;
const uint waterDepthUnknownLayer = 4u;

struct WaterDepthSample {
    uint status;
    float gap;
    vec3 hit;
    vec3 radiance;
};

WaterDepthSample waterDepthGap(vec3 point, vec2 previousUv, ivec2 extent, vec3 waterView, out vec2 uv) {
    uv = projectRayPoint(point);
    if (any(isnan(uv)) || any(isinf(uv)))
        return WaterDepthSample(waterDepthUnknown, 0.0, vec3(0.0), vec3(0.0));
    if (any(lessThan(uv, vec2(0.0))) || any(greaterThanEqual(uv, vec2(1.0))))
        return WaterDepthSample(waterDepthOutside, 0.0, vec3(0.0), vec3(0.0));
    if (!waterForwardClear(previousUv, uv, extent))
        return WaterDepthSample(waterDepthUnknownLayer, 0.0, vec3(0.0), vec3(0.0));

    ivec2 pixel = ivec2(uv * vec2(extent));
    vec4 sampleValue = texelFetch(veiledOpaqueSnapshotTex, pixel, 0);
    if (any(isnan(sampleValue)) || any(isinf(sampleValue)) || sampleValue.a < 0.0 || sampleValue.a > 1.0)
        return WaterDepthSample(waterDepthUnknown, 0.0, vec3(0.0), vec3(0.0));
    if (sampleValue.a == 1.0) return WaterDepthSample(waterDepthSky, 0.0, vec3(0.0), vec3(0.0));

    vec3 hit = viewPointAtDepth((vec2(pixel) + 0.5) / vec2(extent), sampleValue.a);
    if (any(isnan(hit)) || any(isinf(hit)) || hit.z >= waterView.z - waterRayStart)
        return WaterDepthSample(waterDepthUnknown, 0.0, vec3(0.0), vec3(0.0));
    return WaterDepthSample(waterDepthOpaque, hit.z - point.z, hit, sampleValue.rgb);
}

uint waterScreenHit(vec3 waterView, vec3 ray, out WaterDepthSample sampleHit, out float resolvedWeight) {
    resolvedWeight = 0.0;
    ivec2 extent = textureSize(veiledOpaqueSnapshotTex, 0);
    if (any(lessThanEqual(extent, ivec2(0))) || !waterLayersMatch(extent)) return VEILED_WATER_TRANSMISSION_UNKNOWN;

    float lower = waterRayStart;
    vec2 receiverUv = gl_FragCoord.xy / vec2(extent);
    vec2 lowerUv;
    WaterDepthSample initial = waterDepthGap(waterView + lower * ray, receiverUv, extent, waterView, lowerUv);
    if (initial.status == waterDepthUnknown || initial.status == waterDepthUnknownLayer)
        return VEILED_WATER_TRANSMISSION_UNKNOWN;
    if (initial.status == waterDepthOutside || (initial.status == waterDepthOpaque && initial.gap >= 0.0))
        return VEILED_WATER_TRANSMISSION_NO_SCREEN_HIT;

    for (int step = 1; step <= waterSearchSteps; ++step) {
        float upper = mix(waterRayStart, waterRayLimit, float(step) / float(waterSearchSteps));
        vec2 upperUv;
        WaterDepthSample sampleValue = waterDepthGap(waterView + upper * ray, lowerUv, extent, waterView, upperUv);
        if (sampleValue.status == waterDepthUnknown || sampleValue.status == waterDepthUnknownLayer)
            return VEILED_WATER_TRANSMISSION_UNKNOWN;
        if (sampleValue.status == waterDepthOutside) return VEILED_WATER_TRANSMISSION_NO_SCREEN_HIT;
        if (sampleValue.status == waterDepthSky || sampleValue.gap < 0.0) {
            lower = upper;
            lowerUv = upperUv;
            continue;
        }
        for (int refine = 0; refine < 6; ++refine) {
            float middle = 0.5 * (lower + upper);
            vec2 middleUv;
            WaterDepthSample midpoint = waterDepthGap(waterView + middle * ray, lowerUv, extent, waterView, middleUv);
            if (midpoint.status == waterDepthUnknown || midpoint.status == waterDepthUnknownLayer)
                return VEILED_WATER_TRANSMISSION_UNKNOWN;
            if (midpoint.status == waterDepthOutside) return VEILED_WATER_TRANSMISSION_NO_SCREEN_HIT;
            if (midpoint.status == waterDepthSky || midpoint.gap < 0.0) {
                lower = middle;
                lowerUv = middleUv;
            } else {
                upper = middle;
                upperUv = middleUv;
                sampleValue = midpoint;
            }
        }
        if (sampleValue.gap >= waterDepthMatch || distance(waterView + upper * ray, sampleValue.hit) >= waterDepthMatch)
            return VEILED_WATER_TRANSMISSION_NO_SCREEN_HIT;
        sampleHit = sampleValue;
        // Fade across the forward-clear raster footprint at the screen edge and the final search interval.
        vec2 edge = min(upperUv, 1.0 - upperUv) * vec2(extent);
        resolvedWeight = clamp(min(edge.x, edge.y) / waterRasterFootprint, 0.0, 1.0)
            * clamp((waterRayLimit - upper) / waterSearchInterval, 0.0, 1.0);
        return VEILED_WATER_TRANSMISSION_HIT;
    }
    return VEILED_WATER_TRANSMISSION_NO_SCREEN_HIT;
}

bool waterPathMedium(vec3 rayStart, vec3 direction, vec3 endpoint, uint medium,
        bool transmission, out FogResult transfer) {
    transfer = clearFog();
    bool water = medium == VEILED_SCENE_MEDIUM_WATER;
    vec3 start = lpvPosition(rayStart);
    vec3 end = lpvPosition(endpoint);
    float limit = dot(endpoint - rayStart, direction);
    if (limit <= waterRayStart) return false;

    ivec3 cell = ivec3(floor(start + waterRayStart * direction));
    ivec3 steps = ivec3(sign(direction));
    vec3 stride = 1.0 / max(abs(direction), vec3(1e-30));
    vec3 edge = vec3(cell) + vec3(greaterThan(steps, ivec3(0)));
    vec3 next = mix(abs(edge - start) * stride, vec3(1e30), equal(steps, ivec3(0)));
    float distanceAlongRay = waterRayStart;
    float worldHeight = float(cameraPositionInt.y) + cameraPositionFract.y + rayStart.y;
    vec3 sky = transmission ? 0.12 * skyIrradiance() : vec3(0.0);
    float airExtinction = 0.0;
#ifdef VEILED_FOG
    if (transmission) airExtinction = fogExtinction();
#endif
    for (int i = 0; i < 16; ++i) {
        float crossing = cellEventTime(next);
        float segmentEnd = min(crossing, limit);
        int candidates = cellEventCandidates(next, crossing);
        if (crossing <= limit + 0.04 && (candidates & (candidates - 1)) != 0) return false;
        if (!opticalCellKnown(cell)) return false;
        uint data = opticalSceneCell(cell);
        uint waterHeight = veiledWaterHeight(data);
        if (waterHeight > 9u) return false;
        if (waterHeight == 0u && (data & VEILED_SCENE_EMPTY) == 0u) {
            uint model = (data >> VEILED_SCENE_CUBE_SHIFT) & VEILED_SCENE_CUBE_MASK;
            return transmission && model != 0u && !veiledTerrainTranslucentCube(data) && distanceAlongRay >= limit - 0.04
                && all(lessThanEqual(abs(end - (start + direction * distanceAlongRay)), vec3(0.10)));
        }
        if (water && waterHeight == 0u) return false;
        if (waterHeight != 0u) {
            vec3 lower, upper;
            veiledWaterBounds(data, lower, upper);
            vec3 localOrigin = start - vec3(cell);
            bool startsInWater = veiledWaterContains(localOrigin + direction * distanceAlongRay, lower, upper);
            float waterBoundary;
            vec3 outward;
            if (startsInWater != water || veiledWaterBoundary(data, localOrigin, direction, lower, upper,
                    distanceAlongRay, segmentEnd, waterBoundary, outward)) return false;
        }
        if (transmission) {
            veiledSceneMedium(transfer, rayStart, direction, distanceAlongRay, segmentEnd, medium,
                veiledSceneLightLevels(data), worldHeight, airExtinction, sky);
        }
        if (segmentEnd >= limit) return true;

        ivec3 crossed = cellEventAxes(candidates);
        next += vec3(crossed) * stride;
        cell += steps * crossed;
        distanceAlongRay = crossing;
    }
    return false;
}

WaterTransmission veiledWaterTransmission(vec3 waterView, vec3 waterPoint,
        vec3 normal, vec3 incident, int material, VeiledDielectricInterface optics, float angularFootprint) {
    WaterTransmission unresolved = WaterTransmission(vec3(0.0), VEILED_WATER_TRANSMISSION_UNKNOWN, 0u, 0.0);
    uint incidentMedium = isEyeInWater == 1 ? VEILED_SCENE_MEDIUM_WATER : VEILED_SCENE_MEDIUM_AIR;
    vec3 outward;
    if (!veiledRasterWaterNormal(waterPoint, normal, incident, uint(material), incidentMedium, outward))
        return unresolved;
    if (optics.totalInternalReflection) return WaterTransmission(vec3(0.0), VEILED_WATER_TRANSMISSION_INACTIVE, 0u, 0.0);
    bool leavingWater = incidentMedium == VEILED_SCENE_MEDIUM_WATER;
    uint transmittedMedium = leavingWater ? VEILED_SCENE_MEDIUM_AIR : VEILED_SCENE_MEDIUM_WATER;
    vec3 direction = optics.transmittedDirection;
    if ((dot(direction, outward) > 0.0) != leavingWater)
        return unresolved;

    FogResult transfer;
    vec3 camera = playerPointFromView(vec3(0.0));
    if (!waterPathMedium(camera, incident, waterPoint - waterRayStart * incident, incidentMedium, false, transfer))
        return unresolved;
    vec3 directionView = transpose(mat3(gbufferModelViewInverse)) * direction;
    WaterDepthSample screenHit;
    float resolvedWeight;
    uint screenStatus = waterScreenHit(waterView, directionView, screenHit, resolvedWeight);
    vec3 incoming;
    uint exteriorRevision = 0u;
    if (screenStatus == VEILED_WATER_TRANSMISSION_HIT) {
        if (!waterPathMedium(waterPoint, direction, playerPointFromView(screenHit.hit), transmittedMedium, true, transfer))
            return unresolved;
        incoming = screenHit.radiance;
    } else {
        if (screenStatus != VEILED_WATER_TRANSMISSION_NO_SCREEN_HIT || transmittedMedium != VEILED_SCENE_MEDIUM_AIR)
            return WaterTransmission(vec3(0.0), screenStatus, 0u, 0.0);
        // Off-screen continuation requires a frame with no untraced forward geometry.
        if (veiledWaterLayerClear == 0) return unresolved;

        const float start = 2.0 * veiledWaterGeometryInset;
        const float limit = 32.0;
        vec3 origin = waterPoint + outward * start;
        if (veiledExteriorEntry(origin, direction, start, limit) <= 0.0)
            return WaterTransmission(vec3(0.0), screenStatus, 0u, 0.0);

        int work = REFLECTION_WORK;
        int actorWork = REFLECTION_WORK * 4;
        VeiledSceneHit escape = veiledTraceEnvironment(origin, direction, start, limit, 0.0, 0.0,
            transmittedMedium, work, actorWork);
        if (escape.status == VEILED_TRACE_BUDGET)
            return WaterTransmission(vec3(0.0), VEILED_WATER_TRANSMISSION_BUDGET, 0u, 0.0);
        if (!veiledEnvironmentRadiance(escape, origin, direction, angularFootprint, 0u, incoming)) return unresolved;
        incoming *= escape.surfaceTransmission;
        transfer = escape.medium;
        screenStatus = VEILED_WATER_TRANSMISSION_ENVIRONMENT;
        resolvedWeight = 1.0;
        exteriorRevision = escape.exteriorRevision;
    }

    vec3 transmitted = optics.eta * optics.eta * applyAtmosphere(transfer, incoming);
    return any(isnan(transmitted)) || any(isinf(transmitted)) ? unresolved
        : WaterTransmission(transmitted, screenStatus, exteriorRevision, resolvedWeight);
}

#endif
