#ifndef VEILED_WATER_REFRACTION_GLSL
#define VEILED_WATER_REFRACTION_GLSL

#include "/lib/depthRay.glsl"

uniform sampler2D veiledOpaqueSnapshotTex;
uniform bool veiledWaterLayerClear;

const float waterRayLimit = 8.0;
const float waterRayStart = 0.02;
const uint waterTransmissionInactive = 0u;
const uint waterTransmissionHit = 1u;
const uint waterTransmissionUnknown = 2u;
const uint waterTransmissionNoScreenHit = 3u;

struct WaterTransmission {
    vec3 radiance;
    uint status;
};

float waterDepthGap(vec3 point, ivec2 extent, vec3 waterView, out vec3 hit, out vec3 radiance) {
    vec2 uv = projectRayPoint(point);
    if (any(lessThan(uv, vec2(0.0))) || any(greaterThanEqual(uv, vec2(1.0)))) return 1e6;
    ivec2 pixel = ivec2(uv * vec2(extent));
    vec4 sampleValue = texelFetch(veiledOpaqueSnapshotTex, pixel, 0);
    if (sampleValue.a >= 1.0) return -1e6;
    hit = viewPointAtDepth((vec2(pixel) + 0.5) / vec2(extent), sampleValue.a);
    if (hit.z >= waterView.z - waterRayStart) return 1e6;
    radiance = sampleValue.rgb;
    return hit.z - point.z;
}

bool waterScreenHit(vec3 waterView, vec3 ray, out vec3 hit, out vec3 radiance) {
    ivec2 extent = textureSize(veiledOpaqueSnapshotTex, 0);
    if (any(lessThanEqual(extent, ivec2(0)))) return false;
    float lower = waterRayStart;
    if (waterDepthGap(waterView + lower * ray, extent, waterView, hit, radiance) >= 0.0) return false;
    for (int step = 1; step <= 24; ++step) {
        float upper = mix(waterRayStart, waterRayLimit, float(step) / 24.0);
        float gap = waterDepthGap(waterView + upper * ray, extent, waterView, hit, radiance);
        if (gap > 1e5) return false;
        if (gap < 0.0) {
            lower = upper;
            continue;
        }
        for (int refine = 0; refine < 6; ++refine) {
            float middle = 0.5 * (lower + upper);
            gap = waterDepthGap(waterView + middle * ray, extent, waterView, hit, radiance);
            if (gap > 1e5) return false;
            if (gap < 0.0) lower = middle;
            else upper = middle;
        }
        gap = waterDepthGap(waterView + upper * ray, extent, waterView, hit, radiance);
        return gap >= 0.0 && gap < 0.08 && distance(waterView + upper * ray, hit) < 0.08;
    }
    return false;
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
        if (transmission) {
            veiledSceneMedium(transfer, start, direction, cell, distanceAlongRay, segmentEnd,
                waterHeight, veiledSceneLightLevels(data), worldHeight, airExtinction, sky);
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
        vec3 normal, vec3 shadingNormal, vec3 incident, int material) {
    if (!veiledWaterLayerClear || !opticalBaselineDescriptorMatches() || abs(normal.y) < 0.999)
        return WaterTransmission(vec3(0.0), waterTransmissionUnknown);
    vec3 surface = lpvPosition(waterPoint);
    ivec3 cell = ivec3(floor(surface - vec3(0.0, waterRayStart, 0.0)));
    if (!opticalCellKnown(cell) || opticalMaterialId(cell) != uint(material))
        return WaterTransmission(vec3(0.0), waterTransmissionUnknown);
    uint height = (opticalSceneCell(cell) >> VEILED_SCENE_WATER_HEIGHT_SHIFT) & VEILED_SCENE_WATER_HEIGHT_MASK;
    if (height == 0u || height == 9u || abs(surface.y - float(cell.y) - float(height) / 9.0) > waterRayStart)
        return WaterTransmission(vec3(0.0), waterTransmissionUnknown);
    bool leavingWater = isEyeInWater == 1;
    float incidentIor = leavingWater ? veiledWaterIor : 1.0;
    float transmittedIor = leavingWater ? 1.0 : veiledWaterIor;
    if (dot(normal, incident) > 0.0) shadingNormal = -shadingNormal;
    VeiledDielectricInterface optics = veiledInterface(incident, shadingNormal, incidentIor, transmittedIor);
    if (optics.totalInternalReflection) return WaterTransmission(vec3(0.0), waterTransmissionInactive);
    vec3 direction = optics.transmittedDirection;
    if (leavingWater ? direction.y <= 0.0 : direction.y >= 0.0)
        return WaterTransmission(vec3(0.0), waterTransmissionUnknown);
    FogResult transfer;
    vec3 camera = playerPointFromView(vec3(0.0));
    if (!waterPathMedium(camera, incident, waterPoint - waterRayStart * incident, leavingWater, false, transfer))
        return WaterTransmission(vec3(0.0), waterTransmissionUnknown);
    vec3 directionView = transpose(mat3(gbufferModelViewInverse)) * direction;
    vec3 hit, radiance;
    if (!waterScreenHit(waterView, directionView, hit, radiance))
        return WaterTransmission(vec3(0.0), waterTransmissionNoScreenHit);
    if (!waterPathMedium(waterPoint, direction, playerPointFromView(hit), !leavingWater, true, transfer))
        return WaterTransmission(vec3(0.0), waterTransmissionUnknown);
    float eta = incidentIor / transmittedIor;
    return WaterTransmission(eta * eta * applyAtmosphere(transfer, radiance), waterTransmissionHit);
}

#endif
