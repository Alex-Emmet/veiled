#ifndef VEILED_LPV_BLOCK_SHADOW_GLSL
#define VEILED_LPV_BLOCK_SHADOW_GLSL

#include "/lib/lpv/direct_status.glsl"
#include "/lib/lpv/material.glsl"
#include "/lib/lpv/light_sources.glsl"
#include "/lib/lpv/secondary_domain.glsl"
#include "/lib/lpv/cutout_shadow.glsl"
#include "/lib/scene/cell_event.glsl"
#include "/lib/scene/terrain.glsl"

#ifdef VEILED_ACTOR_BLOCKERS
#include "/lib/scene/actors.glsl"
int veiledActorShadowWork = ACTOR_SHADOW_WORK;
bool veiledActorShadowReactive = false;
#endif

struct DirectResult {
    vec3 irradiance;
    bool complete;
    uint flags;
};

struct RayResult {
    vec3 transmission;
    uint flags;
};

bool directUsesBakedFaces(ivec3 cell, uint material) {
    if (materialSupportsDirect(material) && materialShape(material) != OPTICAL_BOUNDARY_PLANE) return false;
    uint data = opticalSceneCell(cell);
    uint model = (data >> VEILED_SCENE_CUBE_SHIFT) & VEILED_SCENE_CUBE_MASK;
    if (model == 0u || model > VEILED_SCENE_CUBE_CAPACITY) return false;

    uint quads = texelFetch(veiledSceneCubeFacesTex, ivec2(int(VEILED_SCENE_TERRAIN_HEADER), int(model) - 1), 0).r;
    return quads != 0u && quads <= VEILED_SCENE_TERRAIN_MAX_QUADS;
}

uint directGeometryFlags(ivec3 cell, uint material, bool baked) {
    if (!opticalCellKnown(cell)) return directMissingBaseline;
    if ((!materialSupportsDirect(material) && !baked)
            || (materialShape(material) == OPTICAL_CROSS_PLANE && !blockCutoutRecordUsable(cell))) {
        return directUnsupportedTopology;
    }
    return 0u;
}

void traceDirectBakedFaces(ivec3 cell, vec3 origin, vec3 direction, float start, float end, int axes,
        inout int work, out bool blocked, out uint flags) {
    float distance;
    vec3 normal;
    vec2 uv;
    bool tinted;
    int status = veiledIntersectTerrain(opticalSceneCell(cell), origin - vec3(cell), direction, start, end,
        axes, 1.0, 0.0, work, distance, normal, uv, tinted);
    blocked = status > 0;
    flags = status == -2 ? directWorkExhausted : (status < 0 ? directUnsupportedTopology : 0u);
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

RayResult traceMaterialSegment(vec3 origin, vec3 direction, ivec3 cell, uint material, ivec3 source,
        uint sourceMaterial, bool hasCutouts, inout int work) {
    float cutoutBias = 0.06 / max(length(direction), 1e-6);
    ivec3 stepCell = ivec3(sign(direction));
    ivec3 faces = ivec3(0, 2, 4) + ivec3(lessThan(stepCell, ivec3(0)));
    vec3 delta = 1.0 / max(abs(direction), vec3(1e-7));
    vec3 boundary = vec3(cell) + vec3(greaterThan(stepCell, ivec3(0)));
    vec3 next = mix(abs(boundary - origin) * delta, vec3(1e10), equal(stepCell, ivec3(0)));
    vec3 transmission = vec3(1.0);
    float entry = 0.0;
    int entryAxes = 0;

    for (int i = 0; i < 16; ++i) {
        float time = cellEventTime(next);
        bool atSource = all(equal(cell, source));
        bool baked = directUsesBakedFaces(cell, material);
        uint flags = directGeometryFlags(cell, material, baked);
        if (flags != 0u) return RayResult(vec3(0.0), flags);

        float exit = atSource ? 1.0 : time;
        if (baked) {
            bool blocked;
            traceDirectBakedFaces(cell, origin, direction, max(entry, 1e-4), exit, entryAxes,
                work, blocked, flags);
            if (flags != 0u || blocked) return RayResult(vec3(0.0), flags);
        } else {
            transmission *= lanternTransmission(origin, direction, cell, material, entry, exit);
        }
        if (hasCutouts && (!atSource || materialFaces(material) != 63u)) {
            transmission *= blockCutoutTransmission(origin, direction, max(entry, cutoutBias), exit, flags);
        }
        if (flags != 0u || atSource || all(equal(transmission, vec3(0.0)))) return RayResult(transmission, flags);

        ivec3 crossedAxes = ivec3(equal(next, vec3(time)));
        int mask = cellEventCandidates(next, time);
        ivec3 entered = cell + stepCell * crossedAxes;

        // A tied crossing must stay open for every ordering of the crossed faces.
        for (int crossed = 0; crossed != mask; crossed = (crossed - mask) & mask) {
            ivec3 from = cell + stepCell * cellEventAxes(crossed);
            if (all(equal(from, source))) continue;
            uint fromMaterial = crossed == 0 ? material : opticalMaterial(from);
            bool fromBaked = crossed == 0 ? baked : directUsesBakedFaces(from, fromMaterial);
            flags = directGeometryFlags(from, fromMaterial, fromBaked);
            if (flags != 0u) return RayResult(vec3(0.0), flags);
            for (int axis = 0; axis < 3; ++axis) {
                int bit = 1 << axis;
                if (((mask ^ crossed) & bit) == 0) continue;
                if (!fromBaked && !materialFaceOpen(fromMaterial, faces[axis])) return RayResult(vec3(0.0), 0u);

                ivec3 to = from;
                to[axis] += stepCell[axis];
                if (all(equal(to, source))) continue;
                uint toMaterial = opticalMaterial(to);
                bool toBaked = directUsesBakedFaces(to, toMaterial);
                flags = directGeometryFlags(to, toMaterial, toBaked);
                if (flags != 0u) return RayResult(vec3(0.0), flags);
                if (!toBaked && !materialFaceOpen(toMaterial, faces[axis] ^ 1)) return RayResult(vec3(0.0), 0u);
                if (toBaked && any(notEqual(to, entered))) {
                    bool blocked;
                    traceDirectBakedFaces(to, origin, direction, time, cellEventUpperTime(time), crossed | bit,
                        work, blocked, flags);
                    if (flags != 0u || blocked) return RayResult(vec3(0.0), flags);
                }
            }
        }

        bool sourceEntered = all(equal(entered, source));
        material = sourceEntered ? sourceMaterial : opticalMaterial(entered);
        if (!sourceEntered && !directUsesBakedFaces(entered, material)) transmission *= materialTransmission(material);
        cell = entered;
        entry = time;
        entryAxes = cellEventMask(equal(next, vec3(time)));
        next += delta * vec3(crossedAxes);
    }

    return RayResult(vec3(0.0), directWorkExhausted);
}

DirectResult sampleFiniteEmitter(vec3 origin, vec3 normal, ivec3 cell, uint receiver,
        ivec3 source, uint emitter, bool hasCutouts, inout int work) {
    vec3 center = vec3(source) + vec3(0.5, materialSourceHeight(emitter), 0.5);
    vec3 delta = center - origin;
    if (dot(delta, delta) >= (directRadius + 0.7) * (directRadius + 0.7))
        return DirectResult(vec3(0.0), true, 0u);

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

        RayResult ray = traceMaterialSegment(origin, segment, cell, receiver, source, emitter, hasCutouts, work);
        if (ray.flags != 0u) return DirectResult(vec3(0.0), false, ray.flags);
#ifdef VEILED_ACTOR_BLOCKERS
        if (any(greaterThan(ray.transmission, vec3(0.0)))) {
            if (!veiledTraceSceneReady) {
                veiledActorShadowReactive = true;
                return DirectResult(vec3(0.0), false, directActorUnavailable);
            }
            VeiledSceneHit actor = veiledTraceActors(playerFromLpv(origin), direction, 0.002,
                sqrt(distanceSquared), 0.0, 0.0, veiledActorShadowWork);
            if (actor.status != VEILED_TRACE_CLEAR_SEGMENT) veiledActorShadowReactive = true;
            if (actor.status == VEILED_TRACE_HIT) continue;
            if (actor.status != VEILED_TRACE_CLEAR_SEGMENT) {
                uint flags = actor.status == VEILED_TRACE_BUDGET ? directWorkExhausted : directActorUnavailable;
                return DirectResult(vec3(0.0), false, flags);
            }
        }
#endif
        float window = 1.0 - distanceSquared / (directRadius * directRadius);
        float falloff = window * window / (1.0 + 3.0 * distanceSquared);
        estimate += ray.transmission * (facing * falloff);
    }
    return DirectResult(0.25 * materialEmission(emitter) * estimate, true, 0u);
}

DirectResult evaluateDirectIrradiance(vec3 receiver, vec3 normal) {
    if (!opticalBaselineDescriptorMatches()) return DirectResult(vec3(0.0), false, directGenerationMismatch);
    if (directCoverageMargin(receiver) < 0.0 || dot(normal, normal) <= 1e-8) {
        return DirectResult(vec3(0.0), false, directMissingBaseline);
    }

    vec3 origin = lpvPosition(receiver);
    ivec3 cell = ivec3(floor(origin));
    uint material = opticalMaterial(cell);
    bool baked = directUsesBakedFaces(cell, material);
    uint flags = directGeometryFlags(cell, material, baked);
    if (flags != 0u || (!baked && materialFaces(material) == 63u)) {
        return DirectResult(vec3(0.0), false, flags | directIncompleteRay);
    }

    const float discoveryRadius = directRadius + cutoutOverhang + lightReceiverOffset;
    ivec3 first = lpvLightBin(ivec3(floor(origin - discoveryRadius)));
    ivec3 last = lpvLightBin(ivec3(floor(origin + discoveryRadius)));
    const int sourceBudget = 128;
    int candidates = 0;
    int geometryWork = 256;
    bool hasCutouts = readDirectStatus(directCutoutDependency) != 0u;
    vec3 direct = vec3(0.0);
    for (int z = first.z; z <= last.z; ++z) {
        for (int y = first.y; y <= last.y; ++y) {
            for (int x = first.x; x <= last.x; ++x) {
                ivec3 bin = ivec3(x, y, z);
                int row = lpvLightBinRow(bin);
                flags = lpvLightSourceFlags(row);
                if (flags != 0u) return DirectResult(vec3(0.0), false, flags);

                for (int word = 0; word < lpvLightSourceWords; ++word) {
                    uint mask = lpvLightSourceMask(row, word);
                    while (mask != 0u) {
                        int bit = lpvFirstLightSourceBit(mask);
                        mask &= mask - 1u;
                        ivec3 source = lpvLightSourceCell(bin, word * 32 + bit);
                        vec3 nearest = clamp(origin, vec3(source), vec3(source) + 1.0) - origin;
                        if (dot(nearest, nearest) >= directRadius * directRadius) continue;
                        if (++candidates > sourceBudget) return DirectResult(vec3(0.0), false, directWorkExhausted);
                        if (!opticalCellKnown(source)) return DirectResult(vec3(0.0), false, directGenerationMismatch);

                        uint emitter = opticalMaterial(source);
                        DirectResult light = sampleFiniteEmitter(origin, normal, cell, material, source, emitter, hasCutouts, geometryWork);
                        if (!light.complete) return light;
                        direct += light.irradiance;
                    }
                }
            }
        }
    }
    if (any(isnan(direct)) || any(isinf(direct))) return DirectResult(vec3(0.0), false, directInvalidNumeric);
    return DirectResult(direct, true, 0u);
}

#endif
