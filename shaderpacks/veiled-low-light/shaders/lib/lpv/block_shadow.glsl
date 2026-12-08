#ifndef VEILED_LPV_BLOCK_SHADOW_GLSL
#define VEILED_LPV_BLOCK_SHADOW_GLSL

#include "/lib/lpv/direct_status.glsl"
#include "/lib/lpv/material.glsl"
#include "/lib/lpv/light_sources.glsl"
#include "/lib/lpv/receiver_sources.glsl"
#include "/lib/lpv/lantern_sources.glsl"
#include "/lib/lpv/secondary_domain.glsl"
#include "/lib/lpv/cutout_shadow.glsl"
#include "/lib/lpv/emitter_bounds.glsl"
#include "/lib/scene/cell_event.glsl"
#include "/lib/scene/terrain.glsl"
#include "/lib/lighting/direct_sample.glsl"
#ifdef VEILED_SURFACE_RECEIVER
#include "/lib/reflection/ggx.glsl"
#endif

#ifdef VEILED_ACTOR_BLOCKERS
#include "/lib/scene/actors.glsl"
uniform bool veiledActorShadowHistoryStable;
int veiledActorShadowWork = ACTOR_SHADOW_WORK;
bool veiledActorShadowReactive = false;

void recordActorShadowQuery(uint status, bool historyEligible) {
    bool resolved = status == VEILED_TRACE_HIT || status == VEILED_TRACE_CLEAR_SEGMENT;
    if (!resolved || !historyEligible) veiledActorShadowReactive = true;
}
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
    uint sources = lpvLightSourceMask(lpvLightBinRow(lpvLightBin(cell)), index / 32, false);
    return (sources & (1u << uint(index & 31))) != 0u;
}

bool directSourceBehindReceiver(vec3 lower, vec3 upper, vec3 origin, vec3 normal, float errorScale) {
    lower -= origin;
    upper -= origin;
    vec3 projected = normal * mix(lower, upper, greaterThanEqual(normal, vec3(0.0)));
    vec3 magnitudes = abs(normal) * max(abs(lower), abs(upper));
    // Cover subtraction, multiplication and summation error in both the bound and the sample test.
    float error = (16.0 / 16777216.0) * (magnitudes.x + magnitudes.y + magnitudes.z) + 1e-36;
    return projected.x + projected.y + projected.z < -errorScale * error;
}

bool directSourceSupportExcluded(vec3 lower, vec3 upper, vec3 origin, vec3 normal) {
    vec3 nearest = clamp(origin, lower, upper) - origin;
    const float radiusSquared = directRadius * directRadius;
    // Include roundoff in both the support distance and the per-source distance comparison.
    const float radiusAllowance = (16.0 / 16777216.0) * radiusSquared;
    return dot(nearest, nearest) > radiusSquared + radiusAllowance
        || directSourceBehindReceiver(lower, upper, origin, normal, 2.0);
}

bool directSourceBinExcluded(ivec3 bin, vec3 origin, vec3 normal) {
    vec3 lower = vec3(lpvLightSourceCell(bin, 0));
    return directSourceSupportExcluded(lower, lower + float(lpvLightBinSize), origin, normal);
}

uint directSourceUncertainty(ivec3 bin, int row, vec3 origin, vec3 normal, inout int work) {
    for (int group = 0; group < lpvLightSourceOccupancyWords; ++group) {
        uint occupied = lpvLightSourceOccupancy(row, group, true);
        while (occupied != 0u) {
            int word = group * 32 + lpvFirstLightSourceBit(occupied);
            occupied &= occupied - 1u;
            if (word >= lpvLightSourceWords) return directGenerationMismatch;
            uint mask = lpvLightSourceMask(row, word, true);
            if (mask == 0u) return directGenerationMismatch;
            while (mask != 0u) {
                if (work <= 0) {
                    recordDirectWorkLimit(directLimitSources);
                    return directWorkExhausted;
                }
                work--;
                int bit = lpvFirstLightSourceBit(mask);
                mask &= mask - 1u;
                ivec3 cell = lpvLightSourceCell(bin, word * 32 + bit);
                if (!opticalCellKnown(cell)) return directGenerationMismatch;
                uint material = opticalMaterial(cell);
                if (materialEmitterKind(material) != OPTICAL_EMITTER_QUADRATURE
                        || materialEmitterGeometry(material) != OPTICAL_EMITTER_GEOMETRY_BAKED_BOUNDS
                        || materialEmissionLevel(material) == 0u) return directGenerationMismatch;
                vec3 lower, upper;
                uint flags = bakedEmitterSupport(cell, lower, upper);
                if (flags != 0u || bakedEmitterHasVolume(lower, upper)) return flags | directGenerationMismatch;
#ifdef DIRECT_STATUS_WRITE
                // Secondary seeds charge the bin to the interval bound after verifying its source support.
                return directIncompleteRay;
#else
                // Include the face displacement and roundoff when the baked bounds are translated into LPV cells.
                const float padding = 2.0 * bakedEmitterFaceOffset;
                if (!directSourceSupportExcluded(vec3(cell) + lower - padding, vec3(cell) + upper + padding,
                        origin, normal)) return directUnsupportedEmitter;
#endif
            }
        }
    }
    return 0u;
}

DirectLightSample veiledSampleDirectEmitter(vec3 origin, vec3 point, ivec3 cell, uint receiver,
        ivec3 source, uint emitter, uvec4 emitterKey, vec3 emitterRadiance, bool hasCutouts,
        bool actorShadowHistoryEligible, inout int work) {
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
        recordActorShadowQuery(actor.status, actorShadowHistoryEligible);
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
#ifdef VEILED_SURFACE_RECEIVER
    if (surface.material.kind != 0 && cosine > 0.0) {
        bool valid;
        vec3 brdf = veiledGgxBrdf(surface.material, surface.shadingNormal, surface.outgoing, lightSample.directionToSource, valid);
        if (valid) result.specularRadiance += brdf * weight;
        else result.flags |= directInvalidNumeric;
    }
#endif
}

vec3 softenedEmitterPoint(vec3 center, vec3 spread, int index) {
    return center + spread * vec3(index < 2 ? 1.0 : -1.0, (index & 1) == 0 ? 1.0 : -1.0,
        index == 0 || index == 3 ? 1.0 : -1.0);
}

// Project softened-power samples toward the receiver to exit the opaque support.
vec3 softenedBoxEmitterPoint(vec3 center, vec3 halfExtent, vec3 start, vec3 receiver, float faceOffset) {
    vec3 segment = receiver - start;
    vec3 bound = center + mix(-halfExtent, halfExtent, greaterThanEqual(segment, vec3(0.0)));
    bvec3 moving = notEqual(segment, vec3(0.0));
    vec3 time = mix(vec3(3.4e38), (bound - start) / mix(vec3(1.0), segment, moving), moving);
    float exit = min(time.x, min(time.y, time.z));
    float distance = length(segment);
    float offset = min(faceOffset, 0.5 * (1.0 - exit) * distance);
    return start + segment * (exit + offset / distance);
}

struct FiniteEmitter {
    vec3 center;
    vec3 halfExtent;
    vec3 spread;
    float faceOffset;
    bool box;
    bool lantern;
};

uint finiteEmitterGeometry(vec3 origin, ivec3 source, uint emitter, out FiniteEmitter geometry) {
    bool bounded = materialEmitterGeometry(emitter) == OPTICAL_EMITTER_GEOMETRY_BAKED_BOUNDS;
    bool lantern = lanternApproximation(emitter);
    bool cube = materialFullCube(emitter);
    bool box = bounded || lantern || cube;
    vec3 center = vec3(source) + vec3(0.5, materialSourceHeight(emitter), 0.5);
    vec3 halfExtent = vec3(0.0), spread = vec3(0.12);
    float faceOffset = 0.0;
    if (bounded) {
        vec3 lower, upper;
        uint flags = boundedEmitterBounds(source, lower, upper);
        if (flags != 0u) return flags;

        center = vec3(source) + 0.5 * (lower + upper);
        halfExtent = 0.5 * (upper - lower);
        spread = halfExtent / sqrt(3.0);
        faceOffset = bakedEmitterFaceOffset;
    } else if (lantern) {
        halfExtent = vec3(3.0, 3.5, 3.0) / 16.0;
        spread = vec3(1.0 / 16.0);
        faceOffset = bakedEmitterFaceOffset;
    } else if (cube) {
        halfExtent = vec3(0.49);
        spread = vec3(0.24);
    }
    if (box && all(lessThanEqual(abs(origin - center), halfExtent))) return directUnsupportedEmitter;
    geometry = FiniteEmitter(center, halfExtent, spread, faceOffset, box, lantern);
    return 0u;
}

const int directSourceBudget = 128;

struct DirectSourceBins {
    ivec3 first;
    ivec3 last;
    ivec3 bin;
    int row;
    int group;
    int word;
    uint occupied;
    uint mask;
    uint flags;
};

bool nextDirectBinSource(inout DirectSourceBins bins, vec3 origin, vec3 normal, inout int uncertaintyWork,
        out ivec3 source) {
    while (bins.mask == 0u) {
        if (bins.occupied != 0u) {
            bins.word = (bins.group - 1) * 32 + lpvFirstLightSourceBit(bins.occupied);
            bins.occupied &= bins.occupied - 1u;
            bins.mask = lpvLightSourceMask(bins.row, bins.word, false);
            continue;
        }
        if (bins.group < lpvLightSourceOccupancyWords) {
            bins.occupied = lpvLightSourceOccupancy(bins.row, bins.group++, false);
            continue;
        }

        if (++bins.bin.x > bins.last.x) {
            bins.bin.x = bins.first.x;
            if (++bins.bin.y > bins.last.y) {
                bins.bin.y = bins.first.y;
                bins.bin.z++;
            }
        }
        if (bins.bin.z > bins.last.z) return false;
        bins.row = lpvLightBinRow(bins.bin);
        bins.flags = lpvLightSourceFlags(bins.row);
        if (bins.flags != 0u) return false;
        bins.flags = directSourceUncertainty(bins.bin, bins.row, origin, normal, uncertaintyWork);
        if (bins.flags != 0u) return false;
        if (!directSourceBinExcluded(bins.bin, origin, normal)) bins.group = 0;
    }

    int bit = lpvFirstLightSourceBit(bins.mask);
    bins.mask &= bins.mask - 1u;
    source = lpvLightSourceCell(bins.bin, bins.word * 32 + bit);
    return true;
}

DirectLightingResult evaluateDirectLighting(vec3 receiver, DirectLightReceiver surface, bool actorShadowHistoryEligible) {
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
    int candidates = 0;
    int uncertaintyWork = directSourceBudget;
    int geometryWork = 256;
    bool hasCutouts = readDirectStatus(directCutoutDependency) != 0u;
    DirectLightingResult direct = DirectLightingResult(vec3(0.0), vec3(0.0), 0u);
    uint listOffset, listCount;
    bool listed = receiverSourceList(origin, listOffset, listCount);
    DirectSourceBins bins = DirectSourceBins(first, last, first - ivec3(1, 0, 0), 0,
        lpvLightSourceOccupancyWords, 0, 0u, 0u, 0u);
    uint terrainIndex = 0u;
    int lanternIndex = 0;
    int lanternCount = -1;
    bool terrain = true;
    while (true) {
        ivec3 source;
        vec3 point;
        vec3 emitted;
        if (terrain) {
            bool found;
            if (listed) {
                found = terrainIndex < listCount;
                if (found) source = receiverListSource(listOffset, terrainIndex++);
            } else {
                found = nextDirectBinSource(bins, origin, surface.geometricNormal, uncertaintyWork, source);
            }
            if (!found) {
                if (bins.flags != 0u) return veiledIncompleteDirectLight(bins.flags);
                terrain = false;
                lanternCount = veiledLanternCount();
                if (lanternCount < 0) return veiledIncompleteDirectLight(directGenerationMismatch);
                continue;
            }
            vec3 nearest = clamp(origin, vec3(source), vec3(source) + 1.0) - origin;
            if (dot(nearest, nearest) >= directRadius * directRadius) continue;
            if (directSourceBehindReceiver(vec3(source), vec3(source) + 1.0, origin, surface.geometricNormal, 1.0))
                continue;
        } else {
            if (lanternIndex >= lanternCount) break;
            ivec4 group = veiledLanternGroup(lanternIndex++);
            if (!veiledLanternAdmitted(group, lanternCount)) {
#ifdef VEILED_ACTOR_BLOCKERS
                veiledActorShadowReactive = true;
#endif
                continue;
            }
            vec4 lantern = veiledLanternSource(lanternIndex - 1);
            point = lpvPosition(lantern.xyz);
            vec3 offset = point - origin;
            if (dot(offset, offset) >= directRadius * directRadius || dot(surface.geometricNormal, offset) <= 0.0)
                continue;
            source = ivec3(floor(point));
            // Share one proxy's energy between all its verified owners.
            emitted = vec3(3.6 * lantern.w);
            if (veiledLanternHasProxy(group.xyz)) {
                emitted = lantern.w * materialEmission(opticalMaterial(group.xyz - cameraPositionInt + lpvSize / 2));
            }
        }
        if (++candidates > directSourceBudget) {
            recordDirectWorkLimit(directLimitSources);
            return veiledIncompleteDirectLight(directWorkExhausted);
        }
        if (terrain && !opticalCellKnown(source)) return veiledIncompleteDirectLight(directGenerationMismatch);

        uint emitter = opticalMaterial(source);
        uvec4 key;
        FiniteEmitter geometry;
        if (terrain) {
            direct.flags = finiteEmitterGeometry(origin, source, emitter, geometry);
            if (direct.flags != 0u) return direct;
            emitted = 0.25 * materialEmission(emitter);
            key = veiledTerrainEmitterKey(source, emitter);
        } else {
            key = veiledLanternEmitterKey(lanternIndex - 1);
        }

        int samples = terrain ? 4 : 1;
        for (int sampleIndex = 0; sampleIndex < samples; sampleIndex++) {
            if (terrain) {
                point = softenedEmitterPoint(geometry.center, geometry.spread, sampleIndex);
                if (geometry.box) {
                    point = softenedBoxEmitterPoint(geometry.center, geometry.halfExtent, point, origin, geometry.faceOffset);
                }
                // Standing lantern endpoints on the floor still belong to the emitter cell.
                if (geometry.lantern) point.y = max(point.y, float(source.y));
                if (any(lessThan(point, vec3(source))) || any(greaterThanEqual(point, vec3(source) + 1.0))) {
                    direct.flags |= directUnsupportedEmitter;
                    return direct;
                }
                if (dot(surface.geometricNormal, point - origin) <= 0.0) continue;
            }
            DirectLightSample lightSample = veiledSampleDirectEmitter(origin, point, cell, material, source,
                emitter, key, emitted, hasCutouts, actorShadowHistoryEligible, geometryWork);
            if (lightSample.flags != 0u) {
                if (!terrain) return veiledIncompleteDirectLight(lightSample.flags);
                direct.flags |= lightSample.flags;
                return direct;
            }
            veiledAccumulateDirectSample(lightSample, surface, direct);
            if (terrain && direct.flags != 0u) return direct;
        }
    }
    if (any(isnan(direct.irradiance)) || any(isinf(direct.irradiance))
            || any(isnan(direct.specularRadiance)) || any(isinf(direct.specularRadiance))) {
        return veiledIncompleteDirectLight(directInvalidNumeric);
    }
    return direct;
}

#endif
