#ifndef VEILED_WATER_REFRACTION_GLSL
#define VEILED_WATER_REFRACTION_GLSL

#include "/lib/depthRay.glsl"
#include "/lib/optics/water_coverage.glsl"
#include "/lib/optics/water_interface.glsl"

uniform sampler2D veiledOpaqueSnapshotTex;

const float waterRayLimit = 8.0;
const float waterRayStart = 0.02;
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

uint waterScreenHit(vec3 waterView, vec3 ray, out WaterDepthSample sampleHit) {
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

    for (int step = 1; step <= 24; ++step) {
        float upper = mix(waterRayStart, waterRayLimit, float(step) / 24.0);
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
                sampleValue = midpoint;
            }
        }
        if (sampleValue.gap >= 0.08 || distance(waterView + upper * ray, sampleValue.hit) >= 0.08)
            return VEILED_WATER_TRANSMISSION_NO_SCREEN_HIT;
        sampleHit = sampleValue;
        return VEILED_WATER_TRANSMISSION_HIT;
    }
    return VEILED_WATER_TRANSMISSION_NO_SCREEN_HIT;
}

bool waterPathMedium(vec3 rayStart, vec3 direction, vec3 endpoint, bool water,
        bool transmission, out FogResult transfer) {
    transfer = clearFog();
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
        uint waterHeight = (data >> VEILED_SCENE_WATER_HEIGHT_SHIFT) & VEILED_SCENE_WATER_HEIGHT_MASK;
        if (waterHeight > 9u) return false;
        bool endsHere = crossing >= limit - 0.04;
        if (waterHeight == 0u && (data & VEILED_SCENE_EMPTY) == 0u) {
            return transmission && endsHere
                && all(lessThanEqual(abs(end - (start + direction * crossing)), vec3(0.10)));
        }
        if (water && waterHeight == 0u) return false;
        if (waterHeight != 0u) {
            float boundary = float(cell.y) + float(waterHeight) / 9.0;
            float entryHeight = start.y + direction.y * distanceAlongRay;
            float exitHeight = start.y + direction.y * segmentEnd;
            if (water ? max(entryHeight, exitHeight) > boundary + 0.002
                    : min(entryHeight, exitHeight) < boundary - 0.002) return false;
        }
        if (transmission && !veiledIntegrateKnownCellMedium(transfer, start, direction, cell, distanceAlongRay, segmentEnd,
                waterHeight, veiledSceneLightLevels(data), worldHeight, airExtinction, sky)) return false;
        if (segmentEnd >= limit) return true;

        ivec3 crossed = cellEventAxes(candidates);
        next += vec3(crossed) * stride;
        cell += steps * crossed;
        distanceAlongRay = crossing;
    }
    return false;
}

WaterTransmission veiledWaterTransmission(vec3 waterView, vec3 waterPoint,
        vec3 normal, vec3 incident, int material, VeiledDielectricInterface optics) {
    if (optics.totalInternalReflection) return WaterTransmission(vec3(0.0), VEILED_WATER_TRANSMISSION_INACTIVE);
    if (!opticalBaselineDescriptorMatches() || abs(normal.y) < 0.999)
        return WaterTransmission(vec3(0.0), VEILED_WATER_TRANSMISSION_UNKNOWN);
    vec3 surface = lpvPosition(waterPoint);
    ivec3 cell = ivec3(floor(surface - vec3(0.0, waterRayStart, 0.0)));
    if (!opticalCellKnown(cell) || opticalMaterialId(cell) != uint(material))
        return WaterTransmission(vec3(0.0), VEILED_WATER_TRANSMISSION_UNKNOWN);
    uint height = (opticalSceneCell(cell) >> VEILED_SCENE_WATER_HEIGHT_SHIFT) & VEILED_SCENE_WATER_HEIGHT_MASK;
    if (height == 0u || height >= 9u || abs(surface.y - float(cell.y) - float(height) / 9.0) > waterRayStart)
        return WaterTransmission(vec3(0.0), VEILED_WATER_TRANSMISSION_UNKNOWN);
    bool leavingWater = isEyeInWater == 1;
    vec3 direction = optics.transmittedDirection;
    if (leavingWater ? direction.y <= 0.0 : direction.y >= 0.0)
        return WaterTransmission(vec3(0.0), VEILED_WATER_TRANSMISSION_UNKNOWN);
    FogResult transfer;
    vec3 camera = playerPointFromView(vec3(0.0));
    if (!waterPathMedium(camera, incident, waterPoint - waterRayStart * incident, leavingWater, false, transfer))
        return WaterTransmission(vec3(0.0), VEILED_WATER_TRANSMISSION_UNKNOWN);
    vec3 directionView = transpose(mat3(gbufferModelViewInverse)) * direction;
    WaterDepthSample screenHit;
    uint screenStatus = waterScreenHit(waterView, directionView, screenHit);
    if (screenStatus != VEILED_WATER_TRANSMISSION_HIT)
        return WaterTransmission(vec3(0.0), screenStatus);
    if (!waterPathMedium(waterPoint, direction, playerPointFromView(screenHit.hit), !leavingWater, true, transfer))
        return WaterTransmission(vec3(0.0), VEILED_WATER_TRANSMISSION_UNKNOWN);
    vec3 transmitted = optics.eta * optics.eta * applyAtmosphere(transfer, screenHit.radiance);
    if (any(isnan(transmitted)) || any(isinf(transmitted)))
        return WaterTransmission(vec3(0.0), VEILED_WATER_TRANSMISSION_UNKNOWN);
    return WaterTransmission(transmitted, VEILED_WATER_TRANSMISSION_HIT);
}

#endif
