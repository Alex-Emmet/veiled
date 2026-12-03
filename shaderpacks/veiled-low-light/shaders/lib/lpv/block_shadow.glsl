#ifndef VEILED_LPV_BLOCK_SHADOW_GLSL
#define VEILED_LPV_BLOCK_SHADOW_GLSL

#include "/lib/lpv/direct_status.glsl"
#include "/lib/lpv/material.glsl"
#include "/lib/lpv/light_sources.glsl"
#include "/lib/lpv/lantern_sources.glsl"
#include "/lib/lpv/secondary_domain.glsl"
#include "/lib/lpv/cutout_shadow.glsl"
#include "/lib/lpv/emitter_bounds.glsl"
#include "/lib/scene/cell_event.glsl"
#include "/lib/scene/terrain.glsl"
#include "/lib/lighting/direct_sample.glsl"
#ifdef VEILED_REFLECTION_RECEIVER
#include "/lib/reflection/ggx.glsl"
#endif

#ifdef VEILED_ACTOR_BLOCKERS
#include "/lib/scene/actors.glsl"
int veiledActorShadowWork = ACTOR_SHADOW_WORK;
bool veiledActorShadowReactive = false;
#endif

struct RayResult {
    vec3 transmission;
    uint flags;
};

const uint directNoBakedGeometry = 0u;
const uint directBakedCube = 1u;
const uint directBakedMesh = 2u;

const uint directLimitSources = 1u;
const uint directLimitTerrain = 2u;
const uint directLimitActors = 3u;
#if VEILED_RENDER_DEBUG == 32
uint veiledDirectWorkLimit = 0u;
#endif

void recordDirectWorkLimit(uint limit) {
#if VEILED_RENDER_DEBUG == 32
    veiledDirectWorkLimit = limit;
#endif
}

uint directBakedGeometry(ivec3 cell, uint material) {
    uint visibility = materialVisibilityKind(material);
    if (visibility != OPTICAL_VISIBILITY_UNKNOWN && visibility != OPTICAL_VISIBILITY_BAKED)
        return directNoBakedGeometry;
    uint data = opticalSceneCell(cell);
    uint model = (data >> VEILED_SCENE_CUBE_SHIFT) & VEILED_SCENE_CUBE_MASK;
    if (model == 0u || model > VEILED_SCENE_CUBE_CAPACITY) return directNoBakedGeometry;

    uvec3 record = texelFetch(veiledSceneCubeFacesTex, ivec2(int(VEILED_SCENE_TERRAIN_HEADER), int(model) - 1), 0).rgb;
    uint generation = (data >> VEILED_SCENE_CUBE_GENERATION_SHIFT) & VEILED_SCENE_CUBE_GENERATION_MASK;
    if (record.b != generation || record.r > VEILED_SCENE_TERRAIN_MAX_QUADS) return directNoBakedGeometry;
    return record.r == 0u ? directBakedCube : directBakedMesh;
}

uint directGeometryFlags(ivec3 cell, uint material, uint geometry) {
    if (!opticalCellKnown(cell)) return directMissingBaseline;
    uint visibility = materialVisibilityKind(material);
    if (((visibility == OPTICAL_VISIBILITY_UNKNOWN || visibility == OPTICAL_VISIBILITY_BAKED)
            && geometry == directNoBakedGeometry)
            || (visibility == OPTICAL_VISIBILITY_CUTOUT && !blockCutoutRecordUsable(cell))) {
        return directUnsupportedTopology;
    }
    return 0u;
}

void traceDirectBakedFaces(ivec3 cell, vec3 origin, vec3 direction, float start, float end, int axes,
        inout int work, out bool blocked, out uint flags) {
    float distance;
    vec3 normal;
    vec4 tangentFrame;
    vec2 uv;
    bool tinted;
    int status = veiledIntersectTerrain(opticalSceneCell(cell), origin - vec3(cell), direction, start, end,
        axes, 1.0, 0.0, false, work, distance, normal, tangentFrame, uv, tinted);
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
        uint geometry = directBakedGeometry(cell, material);
        uint flags = directGeometryFlags(cell, material, geometry);
        if (flags != 0u) return RayResult(vec3(0.0), flags);
        if (geometry == directBakedCube) return RayResult(vec3(0.0), 0u);

        float exit = atSource ? 1.0 : time;
        if (geometry == directBakedMesh) {
            bool blocked;
            traceDirectBakedFaces(cell, origin, direction, max(entry, 1e-4), exit, entryAxes,
                work, blocked, flags);
            if (flags != 0u || blocked) return RayResult(vec3(0.0), flags);
        } else {
            transmission *= lanternTransmission(origin, direction, cell, material, entry, exit);
        }
        if (hasCutouts && (!atSource || materialFaces(material) != 63u)) {
            transmission *= blockCutoutTransmission(origin, direction, max(entry, cutoutBias), exit, work, flags);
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
            uint fromGeometry = crossed == 0 ? geometry : directBakedGeometry(from, fromMaterial);
            flags = directGeometryFlags(from, fromMaterial, fromGeometry);
            if (flags != 0u) return RayResult(vec3(0.0), flags);
            if (fromGeometry == directBakedCube) return RayResult(vec3(0.0), 0u);
            for (int axis = 0; axis < 3; ++axis) {
                int bit = 1 << axis;
                if (((mask ^ crossed) & bit) == 0) continue;
                if (fromGeometry != directBakedMesh && !materialFaceOpen(fromMaterial, faces[axis]))
                    return RayResult(vec3(0.0), 0u);

                ivec3 to = from;
                to[axis] += stepCell[axis];
                if (all(equal(to, source))) continue;
                uint toMaterial = opticalMaterial(to);
                uint toGeometry = directBakedGeometry(to, toMaterial);
                flags = directGeometryFlags(to, toMaterial, toGeometry);
                if (flags != 0u) return RayResult(vec3(0.0), flags);
                if (toGeometry == directBakedCube || (toGeometry != directBakedMesh
                        && !materialFaceOpen(toMaterial, faces[axis] ^ 1))) return RayResult(vec3(0.0), 0u);
                if (toGeometry == directBakedMesh && any(notEqual(to, entered))) {
                    bool blocked;
                    traceDirectBakedFaces(to, origin, direction, time, cellEventUpperTime(time), crossed | bit,
                        work, blocked, flags);
                    if (flags != 0u || blocked) return RayResult(vec3(0.0), flags);
                }
            }
        }

        bool sourceEntered = all(equal(entered, source));
        material = sourceEntered ? sourceMaterial : opticalMaterial(entered);
        if (!sourceEntered && directBakedGeometry(entered, material) != directBakedMesh)
            transmission *= materialTransmission(material);
        cell = entered;
        entry = time;
        entryAxes = cellEventMask(equal(next, vec3(time)));
        next += delta * vec3(crossedAxes);
    }

    return RayResult(vec3(0.0), directWorkExhausted);
}

uvec4 veiledTerrainEmitterKey(ivec3 cell, uint material) {
    return uvec4(cell + cameraPositionInt - lpvSize / 2, materialShape(material));
}

bool veiledDirectTerrainEmitterCovered(uvec4 emitterKey, vec3 receiver, vec3 geometricNormal) {
    ivec3 cell = ivec3(emitterKey.xyz) - cameraPositionInt + lpvSize / 2;
    if (!opticalCellKnown(cell)) return false;
    uint material = opticalMaterial(cell);
    if (materialShape(material) != emitterKey.w || materialEmitterKind(material) != OPTICAL_EMITTER_QUADRATURE)
        return false;

    vec3 delta = vec3(cell) + 0.5 - lpvPosition(receiver);
    vec3 farthest = abs(delta) + 0.5;
    if (dot(farthest, farthest) >= directRadius * directRadius
            || dot(geometricNormal, delta) <= 0.5 * dot(abs(geometricNormal), vec3(1.0))) return false;

    ivec3 local = (cell + lpvLightBinOffset()) & (lpvLightBinSize - 1);
    int index = local.x + lpvLightBinSize * (local.y + lpvLightBinSize * local.z);
    uint sources = lpvLightSourceMask(lpvLightBinRow(lpvLightBin(cell)), index / 32);
    return (sources & (1u << uint(index & 31))) != 0u;
}

bool directSourceBehindReceiver(ivec3 cell, vec3 origin, vec3 normal) {
    vec3 lower = vec3(cell) - origin;
    vec3 upper = vec3(cell) + 1.0 - origin;
    vec3 projected = normal * mix(lower, upper, greaterThanEqual(normal, vec3(0.0)));
    vec3 magnitudes = abs(normal) * max(abs(lower), abs(upper));
    // Cover subtraction, multiplication and summation error in both the bound and the sample test.
    float error = (16.0 / 16777216.0) * (magnitudes.x + magnitudes.y + magnitudes.z) + 1e-36;
    return projected.x + projected.y + projected.z < -error;
}

DirectLightSample veiledSampleDirectEmitter(vec3 origin, vec3 point, ivec3 cell, uint receiver,
        ivec3 source, uint emitter, uvec4 emitterKey, vec3 emitterRadiance, bool hasCutouts, inout int work) {
    vec3 segment = point - origin;
    float distanceSquared = dot(segment, segment);
    DirectLightSample lightSample = DirectLightSample(vec3(0.0), sqrt(distanceSquared), vec3(0.0), emitterKey, 0u);
    if (distanceSquared <= 0.0 || distanceSquared >= directRadius * directRadius) return lightSample;
    lightSample.directionToSource = segment / lightSample.distance;

    RayResult ray = traceMaterialSegment(origin, segment, cell, receiver, source, emitter, hasCutouts, work);
    lightSample.flags = ray.flags;
    if (lightSample.flags != 0u) {
        if (lightSample.flags == directWorkExhausted) recordDirectWorkLimit(directLimitTerrain);
        return lightSample;
    }
#ifdef VEILED_ACTOR_BLOCKERS
    if (any(greaterThan(ray.transmission, vec3(0.0)))) {
        if (!veiledTraceSceneReady) {
            veiledActorShadowReactive = true;
            lightSample.flags = directActorUnavailable;
            return lightSample;
        }
        VeiledSceneHit actor = veiledTraceActors(playerFromLpv(origin), lightSample.directionToSource, 0.002,
            lightSample.distance, 0.0, 0.0, veiledActorShadowWork);
        if (actor.status != VEILED_TRACE_CLEAR_SEGMENT) veiledActorShadowReactive = true;
        if (actor.status == VEILED_TRACE_HIT) return lightSample;
        if (actor.status != VEILED_TRACE_CLEAR_SEGMENT) {
            if (actor.status == VEILED_TRACE_BUDGET) recordDirectWorkLimit(directLimitActors);
            lightSample.flags = actor.status == VEILED_TRACE_BUDGET ? directWorkExhausted : directActorUnavailable;
            return lightSample;
        }
    }
#endif
    float window = 1.0 - distanceSquared / (directRadius * directRadius);
    float falloff = window * window / (1.0 + 3.0 * distanceSquared);
    lightSample.incidentWeight = veiledPi * emitterRadiance * ray.transmission * falloff;
    return lightSample;
}

void veiledAccumulateDirectSample(DirectLightSample lightSample, DirectLightReceiver surface,
        inout DirectLightingResult result) {
    float cosine = max(dot(surface.shadingNormal, lightSample.directionToSource), 0.0);
    vec3 weight = lightSample.incidentWeight * cosine;
    result.irradiance += weight;
#ifdef VEILED_REFLECTION_RECEIVER
    if (surface.material.kind != 0 && cosine > 0.0) {
        bool valid;
        vec3 brdf = veiledGgxBrdf(surface.material, surface.shadingNormal, surface.outgoing, lightSample.directionToSource, valid);
        if (valid) result.specularRadiance += brdf * weight;
        else result.flags |= directInvalidNumeric;
    }
#endif
}

void accumulateFiniteEmitter(vec3 origin, DirectLightReceiver surface, ivec3 cell, uint receiver,
        ivec3 source, uint emitter, bool hasCutouts, inout int work, inout DirectLightingResult result) {
    bool bounded = materialEmitterGeometry(emitter) == OPTICAL_EMITTER_GEOMETRY_BAKED_BOUNDS;
    vec3 center;
    vec3 tangent = vec3(0.0), bitangent = vec3(0.0);
    if (bounded) {
        vec3 lower, upper;
        result.flags |= boundedEmitterBounds(source, lower, upper);
        if (result.flags != 0u) return;

        vec3 local = 0.5 * (lower + upper);
        vec3 delta = origin - vec3(source) - local;
        vec3 axis = abs(delta);
        int face = axis.x > max(axis.y, axis.z) ? 0 : (axis.y > axis.z ? 1 : 2);
        local[face] = delta[face] < 0.0 ? lower[face] - 1e-4 : upper[face] + 1e-4;
        if (local[face] <= 0.0 || local[face] >= 1.0) {
            result.flags |= directUnsupportedEmitter;
            return;
        }
        int u = (face + 1) % 3, v = (face + 2) % 3;
        tangent[u] = 0.5 * (upper[u] - lower[u]) / sqrt(3.0);
        bitangent[v] = 0.5 * (upper[v] - lower[v]) / sqrt(3.0);
        center = vec3(source) + local;
    } else {
        center = vec3(source) + vec3(0.5, materialSourceHeight(emitter), 0.5);
        vec3 delta = center - origin;
        if (dot(delta, delta) >= (directRadius + 0.7) * (directRadius + 0.7)) return;

        vec3 axis = abs(delta);
        int face = axis.x > max(axis.y, axis.z) ? 0 : (axis.y > axis.z ? 1 : 2);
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
    }

    for (int index = 0; index < 4; index++) {
        vec3 point = center + ((index & 1) == 0 ? tangent : -tangent)
            + ((index & 2) == 0 ? bitangent : -bitangent);
        if (bounded && (!all(greaterThan(point, vec3(source))) || !all(lessThan(point, vec3(source) + 1.0)))) {
            result.flags |= directUnsupportedEmitter;
            return;
        }
        if (dot(surface.geometricNormal, point - origin) <= 0.0) continue;
        DirectLightSample lightSample = veiledSampleDirectEmitter(origin, point, cell, receiver, source, emitter,
            veiledTerrainEmitterKey(source, emitter),
            0.25 * materialEmission(emitter), hasCutouts, work);
        result.flags |= lightSample.flags;
        if (result.flags != 0u) return;
        veiledAccumulateDirectSample(lightSample, surface, result);
        if (result.flags != 0u) return;
    }
}

DirectLightingResult evaluateDirectLighting(vec3 receiver, DirectLightReceiver surface) {
    if (!opticalBaselineDescriptorMatches()) return veiledIncompleteDirectLight(directGenerationMismatch);
    if (directCoverageMargin(receiver) < 0.0 || dot(surface.geometricNormal, surface.geometricNormal) <= 1e-8) {
        return veiledIncompleteDirectLight(directMissingBaseline);
    }

    vec3 origin = lpvPosition(receiver);
    ivec3 cell = ivec3(floor(origin));
    uint material = opticalMaterial(cell);
    uint geometry = directBakedGeometry(cell, material);
    uint flags = directGeometryFlags(cell, material, geometry);
    if (flags != 0u || geometry == directBakedCube
            || (geometry != directBakedMesh && materialFaces(material) == 63u)) {
        return veiledIncompleteDirectLight(flags | directIncompleteRay);
    }

    const float discoveryRadius = directRadius + cutoutOverhang + lightReceiverOffset;
    ivec3 first = lpvLightBin(ivec3(floor(origin - discoveryRadius)));
    ivec3 last = lpvLightBin(ivec3(floor(origin + discoveryRadius)));
    const int sourceBudget = 128;
    int candidates = 0;
    int geometryWork = 256;
    bool hasCutouts = readDirectStatus(directCutoutDependency) != 0u;
    DirectLightingResult direct = DirectLightingResult(vec3(0.0), vec3(0.0), 0u);
    for (int z = first.z; z <= last.z; ++z) {
        for (int y = first.y; y <= last.y; ++y) {
            for (int x = first.x; x <= last.x; ++x) {
                ivec3 bin = ivec3(x, y, z);
                int row = lpvLightBinRow(bin);
                flags = lpvLightSourceFlags(row);
                if (flags != 0u) return veiledIncompleteDirectLight(flags);

                for (int group = 0; group < lpvLightSourceOccupancyWords; ++group) {
                    uint occupied = lpvLightSourceOccupancy(row, group);
                    while (occupied != 0u) {
                        int word = group * 32 + lpvFirstLightSourceBit(occupied);
                        occupied &= occupied - 1u;
                        uint mask = lpvLightSourceMask(row, word);
                        while (mask != 0u) {
                            int bit = lpvFirstLightSourceBit(mask);
                            mask &= mask - 1u;
                            ivec3 source = lpvLightSourceCell(bin, word * 32 + bit);
                            vec3 nearest = clamp(origin, vec3(source), vec3(source) + 1.0) - origin;
                            if (dot(nearest, nearest) >= directRadius * directRadius) continue;
                            if (directSourceBehindReceiver(source, origin, surface.geometricNormal)) continue;
                            if (++candidates > sourceBudget) {
                                recordDirectWorkLimit(directLimitSources);
                                return veiledIncompleteDirectLight(directWorkExhausted);
                            }
                            if (!opticalCellKnown(source)) return veiledIncompleteDirectLight(directGenerationMismatch);

                            uint emitter = opticalMaterial(source);
                            accumulateFiniteEmitter(origin, surface, cell, material, source, emitter, hasCutouts, geometryWork, direct);
                            if (direct.flags != 0u) return direct;
                        }
                    }
                }
            }
        }
    }
    int lanternCount = veiledLanternCount();
    if (lanternCount < 0) return veiledIncompleteDirectLight(directGenerationMismatch);
    for (int index = 0; index < lanternCount; ++index) {
        ivec4 group = veiledLanternGroup(index);
        if (!veiledLanternAdmitted(group, lanternCount)) continue;
        vec4 lantern = veiledLanternSource(index);
        vec3 point = lpvPosition(lantern.xyz);
        vec3 offset = point - origin;
        if (dot(offset, offset) >= directRadius * directRadius || dot(surface.geometricNormal, offset) <= 0.0) continue;
        if (++candidates > sourceBudget) {
            recordDirectWorkLimit(directLimitSources);
            return veiledIncompleteDirectLight(directWorkExhausted);
        }

        ivec3 source = ivec3(floor(point));
        uint materialAtSource = opticalMaterial(source);
        ivec3 proxy = group.xyz;
        // Share one proxy's energy between all its verified owners.
        vec3 emitted = vec3(3.6 * lantern.w);
        if (veiledLanternHasProxy(proxy)) {
            emitted = lantern.w * materialEmission(opticalMaterial(proxy - cameraPositionInt + lpvSize / 2));
        }
        DirectLightSample lightSample = veiledSampleDirectEmitter(origin, point, cell, material, source,
            materialAtSource, veiledLanternEmitterKey(index), emitted, hasCutouts, geometryWork);
        if (lightSample.flags != 0u) return veiledIncompleteDirectLight(lightSample.flags);
        veiledAccumulateDirectSample(lightSample, surface, direct);
    }
    if (any(isnan(direct.irradiance)) || any(isinf(direct.irradiance))
            || any(isnan(direct.specularRadiance)) || any(isinf(direct.specularRadiance))) {
        return veiledIncompleteDirectLight(directInvalidNumeric);
    }
    return direct;
}

#endif
