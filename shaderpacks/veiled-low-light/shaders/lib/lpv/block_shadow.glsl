#ifndef VEILED_LPV_BLOCK_SHADOW_GLSL
#define VEILED_LPV_BLOCK_SHADOW_GLSL

#include "/lib/lpv/direct_status.glsl"
#include "/lib/lpv/material.glsl"
#include "/lib/lpv/light_sources.glsl"
#include "/lib/lpv/secondary_domain.glsl"
#include "/lib/lpv/cutout_shadow.glsl"

#ifdef VEILED_ACTOR_BLOCKERS
#include "/lib/scene/actors.glsl"
int veiledActorShadowWork = REFLECTION_WORK * 16;
bool veiledActorShadowReactive = false;
#endif

struct DirectResult {
    vec3 irradiance;
    bool complete;
};

struct RayResult {
    vec3 transmission;
    bool complete;
};

ivec3 blockRayAxes(int mask) {
    return ivec3(mask & 1, (mask >> 1) & 1, (mask >> 2) & 1);
}

bool lanternApproximation(uint material) {
    uint shape = materialShape(material);
    return shape == OPTICAL_STANDING_LANTERN_APPROXIMATION || shape == OPTICAL_HANGING_LANTERN_APPROXIMATION;
}

bool lanternBoxHit(vec3 origin, vec3 direction, vec3 lower, vec3 upper, float entry, float exit) {
    bvec3 parallel = lessThan(abs(direction), vec3(1e-7));
    for (int axis = 0; axis < 3; axis++) {
        if (parallel[axis] && (origin[axis] < lower[axis] || origin[axis] > upper[axis])) return false;
    }

    vec3 inverse = 1.0 / mix(direction, vec3(1.0), parallel);
    vec3 a = (lower - origin) * inverse;
    vec3 b = (upper - origin) * inverse;
    vec3 near = mix(min(a, b), vec3(-1e10), parallel);
    vec3 far = mix(max(a, b), vec3(1e10), parallel);
    return max(entry, max(near.x, max(near.y, near.z))) < min(exit, min(far.x, min(far.y, far.z)));
}

float lanternTransmission(vec3 origin, vec3 direction, ivec3 cell, uint material, float entry, float exit) {
    if (!lanternApproximation(material)) return 1.0;

    // The 26.3 templates share the body and lid. Boxes enclose the cutout handle and chain.
    bool hanging = materialShape(material) == OPTICAL_HANGING_LANTERN_APPROXIMATION;
    vec3 local = origin - vec3(cell);
    vec3 shift = vec3(0.0, hanging ? 1.0 / 16.0 : 0.0, 0.0);
    if (lanternBoxHit(local, direction, vec3(5, 0, 5) / 16.0 + shift,
            vec3(11, 7, 11) / 16.0 + shift, entry, exit)
        || lanternBoxHit(local, direction, vec3(6, 7, 6) / 16.0 + shift,
            vec3(10, 9, 10) / 16.0 + shift, entry, exit)
        || lanternBoxHit(local, direction, vec3(6.9, 9, 6.9) / 16.0 + shift,
            vec3(9.1, hanging ? 16.0 : 11.0, 9.1) / 16.0, entry, exit)) return 0.0;
    return 1.0;
}

RayResult traceMaterialSegment(vec3 origin, vec3 direction, ivec3 cell, uint material, ivec3 source, uint sourceMaterial) {
    float cutoutBias = 0.06 / max(length(direction), 1e-6);
    if (all(equal(cell, source))) {
        float visibility = lanternTransmission(origin, direction, cell, sourceMaterial, 0.0, 1.0)
            * blockCutoutTransmission(origin, direction, cutoutBias, 1.0);
        return RayResult(vec3(visibility), true);
    }

    ivec3 stepCell = ivec3(sign(direction));
    ivec3 faces = ivec3(0, 2, 4) + ivec3(lessThan(stepCell, ivec3(0)));
    vec3 delta = 1.0 / max(abs(direction), vec3(1e-7));
    vec3 boundary = vec3(cell) + vec3(greaterThan(stepCell, ivec3(0)));
    vec3 next = mix(abs(boundary - origin) * delta, vec3(1e10), equal(stepCell, ivec3(0)));
    vec3 transmission = vec3(1.0);
    float entry = 0.0;

    for (int i = 0; i < 16; ++i) {
        float time = min(next.x, min(next.y, next.z));
        transmission *= lanternTransmission(origin, direction, cell, material, entry, time)
            * blockCutoutTransmission(origin, direction, max(entry, cutoutBias), time);
        if (all(equal(transmission, vec3(0.0)))) return RayResult(transmission, true);
        ivec3 tied = ivec3(lessThanEqual(next, vec3(time + 1e-6)));
        int mask = tied.x + 2 * tied.y + 4 * tied.z;
        ivec3 entered = cell + stepCell * tied;
        bool atSource = all(equal(entered, source));
        if (!opticalCellKnown(entered)) return RayResult(vec3(0.0), false);
        uint enteredMaterial = atSource ? sourceMaterial : opticalMaterial(entered);

        // A tied crossing must stay open for every ordering of the crossed faces.
        for (int crossed = 0; crossed != mask; crossed = (crossed - mask) & mask) {
            ivec3 from = cell + stepCell * blockRayAxes(crossed);
            if (!opticalCellKnown(from)) return RayResult(vec3(0.0), false);
            uint fromMaterial = crossed == 0 ? material : opticalMaterial(from);
            for (int axis = 0; axis < 3; ++axis) {
                int bit = 1 << axis;
                if (((mask ^ crossed) & bit) == 0) continue;
                if (!materialFaceOpen(fromMaterial, faces[axis])) return RayResult(vec3(0.0), true);

                bool entersEnd = (crossed | bit) == mask;
                if (entersEnd && atSource) continue;
                ivec3 to = from;
                to[axis] += stepCell[axis];
                if (!opticalCellKnown(to)) return RayResult(vec3(0.0), false);
                uint toMaterial = entersEnd ? enteredMaterial : opticalMaterial(to);
                if (!materialFaceOpen(toMaterial, faces[axis] ^ 1)) return RayResult(vec3(0.0), true);
            }
        }

        if (atSource) {
            transmission *= lanternTransmission(origin, direction, entered, sourceMaterial, time, 1.0);
            if (materialFaces(enteredMaterial) != 63u) {
                transmission *= blockCutoutTransmission(origin, direction, max(time, cutoutBias), 1.0);
            }
            return RayResult(transmission, true);
        }

        transmission *= materialTransmission(enteredMaterial);
        material = enteredMaterial;
        cell = entered;
        entry = time;
        next += delta * vec3(tied);
    }

    return RayResult(vec3(0.0), false);
}

DirectResult sampleFiniteEmitter(vec3 origin, vec3 normal, ivec3 cell, uint receiver,
        ivec3 source, uint emitter) {
    vec3 center = vec3(source) + vec3(0.5, materialSourceHeight(emitter), 0.5);
    vec3 delta = center - origin;
    if (dot(delta, delta) >= (directRadius + 0.7) * (directRadius + 0.7))
        return DirectResult(vec3(0.0), true);

    vec3 axis = abs(delta);
    int face = axis.x > max(axis.y, axis.z) ? 0 : (axis.y > axis.z ? 1 : 2);
    vec3 tangent = vec3(0.0), bitangent = vec3(0.0);
    float radius = materialFullCube(emitter) ? 0.24 : 0.12;
    if (lanternApproximation(emitter)) {
        // Four equal samples on the facing side of the body, outside the opaque bounds.
        face = axis.x > axis.z ? 0 : 2;
        center[face] -= (delta[face] < 0.0 ? -1.0 : 1.0) * (3.0 / 16.0 + 1e-4);
        radius = 1.0 / 16.0;
    }
    tangent[(face + 1) % 3] = radius;
    bitangent[(face + 2) % 3] = radius;
    if (materialFullCube(emitter)) center[face] -= sign(delta[face]) * 0.49;

    vec3 estimate = vec3(0.0);
    for (int index = 0; index < 4; index++) {
        vec3 point = center + ((index & 1) == 0 ? tangent : -tangent)
            + ((index & 2) == 0 ? bitangent : -bitangent);
        vec3 segment = point - origin;
        float distanceSquared = dot(segment, segment);
        if (distanceSquared >= directRadius * directRadius) continue;
        vec3 direction = segment * inversesqrt(max(distanceSquared, 1e-6));
        float facing = max(0.0, dot(normal, direction));
        if (facing == 0.0) continue;

        RayResult ray = traceMaterialSegment(origin, segment, cell, receiver, source, emitter);
        if (!ray.complete) return DirectResult(vec3(0.0), false);
#ifdef VEILED_ACTOR_BLOCKERS
        if (veiledTraceSceneReady && any(greaterThan(ray.transmission, vec3(0.0)))) {
            VeiledSceneHit actor = veiledTraceActors(playerFromLpv(origin), direction, 0.002,
                sqrt(distanceSquared), veiledActorShadowWork);
            if (actor.status != VEILED_TRACE_MISS) veiledActorShadowReactive = true;
            if (actor.status == VEILED_TRACE_INCOMPLETE) return DirectResult(vec3(0.0), false);
            if (actor.status == VEILED_TRACE_HIT) continue;
        }
#endif
        float window = 1.0 - distanceSquared / (directRadius * directRadius);
        float falloff = window * window / (1.0 + 3.0 * distanceSquared);
        estimate += ray.transmission * (facing * falloff);
    }
    return DirectResult(0.25 * materialEmission(emitter) * estimate, true);
}

DirectResult evaluateDirectIrradiance(vec3 receiver, vec3 normal) {
    DirectResult incomplete = DirectResult(vec3(0.0), false);
    if (!opticalBaselineDescriptorMatches() || readDirectStatus(directSourceFlags) != 0u
            || directCoverageMargin(receiver) < 0.0 || dot(normal, normal) <= 1e-8) return incomplete;

    vec3 origin = lpvPosition(receiver);
    ivec3 cell = ivec3(floor(origin));
    if (!opticalCellKnown(cell)) return incomplete;
    uint material = opticalMaterial(cell);
    if (materialFaces(material) == 63u) return incomplete;

    ivec3 first = lpvLightBin(ivec3(floor(origin - directRadius)));
    ivec3 last = lpvLightBin(ivec3(floor(origin + directRadius)));
    vec3 direct = vec3(0.0);
    for (int z = first.z; z <= last.z; ++z) {
        for (int y = first.y; y <= last.y; ++y) {
            for (int x = first.x; x <= last.x; ++x) {
                ivec3 bin = ivec3(x, y, z);
                int count = lpvLightSourceCount(bin);
                if (count > lpvLightSourceCapacity) return incomplete;

                for (int i = 0; i < count; ++i) {
                    ivec3 source = lpvLightSourceCell(bin, i);
                    if (!opticalCellKnown(source)) return incomplete;
                    uint sourceMaterial = opticalMaterial(source);
                    DirectResult light = sampleFiniteEmitter(origin, normal, cell, material, source, sourceMaterial);
                    if (!light.complete) return incomplete;
                    direct += light.irradiance;
                }
            }
        }
    }
    if (any(isnan(direct)) || any(isinf(direct))) return incomplete;
    return DirectResult(direct, true);
}

#endif
