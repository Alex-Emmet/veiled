#ifndef VEILED_LPV_BLOCK_SHADOW_GLSL
#define VEILED_LPV_BLOCK_SHADOW_GLSL

#include "/lib/lpv/direct_status.glsl"
#include "/lib/lpv/material.glsl"
#include "/lib/lpv/light_sources.glsl"
#include "/lib/lpv/receiver_sources.glsl"
#include "/lib/lpv/lantern_sources.glsl"
#include "/lib/lpv/direct_domain.glsl"
#include "/lib/lpv/cutout_occupancy.glsl"
#include "/lib/lpv/emitter_bounds.glsl"
#include "/lib/scene/cell_event.glsl"
#include "/lib/scene/terrain.glsl"
#include "/lib/lighting/direct_sample.glsl"
#include "/lib/lighting/direct_sampling.glsl"
#ifdef VEILED_SURFACE_RECEIVER
#include "/lib/reflection/ggx.glsl"
#endif

#if defined(VEILED_DIRECT_PRECISE_BOUNDS) || defined(DIRECT_STATUS_WRITE)
#define VEILED_DIRECT_PRECISE precise
#else
#define VEILED_DIRECT_PRECISE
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
uint veiledActorShadowFlags = 0u;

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
    if (record.b != generation || record.r > VEILED_SCENE_TERRAIN_MAX_QUADS
            || (record.g & VEILED_SCENE_TERRAIN_TRANSLUCENT_CUBE) != 0u) return directNoBakedGeometry;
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

uint directTraceGeometryFlags(ivec3 cell, uint material, uint geometry, bool wide) {
#ifdef VEILED_WIDE_LOCAL_LIGHTS_ACTIVE
    if (wide) {
        if (!wideOpticalCellKnown(cell)) return directMissingBaseline;
        uint visibility = materialVisibilityKind(material);
        if ((visibility == OPTICAL_VISIBILITY_UNKNOWN || visibility == OPTICAL_VISIBILITY_BAKED)
                && geometry == directNoBakedGeometry) return directUnsupportedTopology;
        return 0u;
    }
#endif
    return directGeometryFlags(cell, material, geometry);
}

void traceDirectBakedFaces(ivec3 cell, vec3 origin, vec3 direction, float start, float end, int axes,
        inout int work, out bool blocked, out uint flags) {
    float distance;
    vec3 normal;
    vec4 tangentFrame;
    vec2 uv;
    vec4 spriteBounds;
    bool tinted;
    int status = veiledIntersectTerrain(opticalSceneCell(cell), origin - vec3(cell), direction, start, end,
        axes, 1.0, 0.0, false, true, work, distance, normal, tangentFrame, uv, spriteBounds, tinted);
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

#ifdef VEILED_WIDE_LOCAL_LIGHTS_ACTIVE
bool wideCutoutOwnersCertifiedEmpty(ivec3 first, ivec3 last) {
    if (!directScenePublished(frameCounter)
            || !lpvLightSourceDomainInside(first) || !lpvLightSourceDomainInside(last)) return false;

    ivec3 firstBin = lpvLightBin(first), lastBin = lpvLightBin(last);
    for (int z = firstBin.z; z <= lastBin.z; ++z) {
        for (int y = firstBin.y; y <= lastBin.y; ++y) {
            for (int x = firstBin.x; x <= lastBin.x; ++x) {
                ivec3 bin = ivec3(x, y, z);
                int row = lpvLightBinRow(bin);
                if (!lpvLightBinMatches(bin, row) || lpvLightSourceDomainFlags(row) != 0u
                        || lpvLightSourceWord(ivec2(lpvLightSourceCutouts, row)) != 0u
                        || lpvLightSourceWord(ivec2(lpvLightSourceOuterCutouts, row)) != 0u) return false;
            }
        }
    }
    return true;
}

uint wideCutoutSegmentFlags(vec3 origin, vec3 direction, float entry, float exit, inout int work) {
    if (exit <= entry) return 0u;

    vec3 a = origin + entry * direction;
    vec3 b = origin + exit * direction;
    ivec3 first = ivec3(floor(min(a, b) - vec3(cutoutOverhang, 0.0, cutoutOverhang)));
    ivec3 last = ivec3(floor(max(a, b) + vec3(cutoutOverhang)));
    if (wideCutoutOwnersCertifiedEmpty(first, last)) return 0u;
    for (int z = first.z; z <= last.z; ++z) {
        for (int y = first.y; y <= last.y; ++y) {
            for (int x = first.x; x <= last.x; ++x) {
                if (work <= 0) return directWorkExhausted;
                --work;
                ivec3 owner = ivec3(x, y, z);
                if (!wideOpticalCellKnown(owner)) return directMissingBaseline;
                if (materialShape(opticalMaterial(owner)) == OPTICAL_CROSS_PLANE) return directUnsupportedTopology;
            }
        }
    }
    return 0u;
}
#endif

RayResult traceMaterialSegment(vec3 origin, vec3 direction, ivec3 cell, uint material, ivec3 source,
        uint sourceMaterial, bool hasCutouts, bool wide, inout int work) {
    float cutoutBias = 0.06 / max(length(direction), 1e-6);
    ivec3 stepCell = ivec3(sign(direction));
    ivec3 faces = ivec3(0, 2, 4) + ivec3(lessThan(stepCell, ivec3(0)));
    vec3 delta = 1.0 / max(abs(direction), vec3(1e-7));
    vec3 boundary = vec3(cell) + vec3(greaterThan(stepCell, ivec3(0)));
    vec3 next = mix(abs(boundary - origin) * delta, vec3(1e10), equal(cell, source));
    vec3 transmission = vec3(1.0);
    float entry = 0.0;
    int entryAxes = 0;
    bool cutoutSummaryCurrent = hasCutouts && directScenePublished(frameCounter);

    for (int i = 0; i < int(VEILED_LPV_DIRECT_DDA_EVENTS); ++i) {
        float time = cellEventTime(next);
        bool atSource = all(equal(cell, source));
        uint geometry = directBakedGeometry(cell, material);
        uint flags = directTraceGeometryFlags(cell, material, geometry, wide);
        if (flags != 0u) return RayResult(vec3(0.0), flags);
        if (geometry == directBakedCube) return RayResult(vec3(0.0), 0u);

        float exit = atSource ? 1.0 : min(time, 1.0);
#ifdef VEILED_WIDE_LOCAL_LIGHTS_ACTIVE
        if (wide) {
            flags = wideCutoutSegmentFlags(origin, direction, entry, exit, work);
            if (flags != 0u) return RayResult(vec3(0.0), flags);
        }
#endif
        if (geometry == directBakedMesh) {
            bool blocked;
            traceDirectBakedFaces(cell, origin, direction, max(entry, 1e-4), exit, entryAxes,
                work, blocked, flags);
            if (flags != 0u || blocked) return RayResult(vec3(0.0), flags);
        } else {
            transmission *= lanternTransmission(origin, direction, cell, material, entry, exit);
        }
        if (hasCutouts && (!atSource || materialFaces(material) != 63u)) {
            float cutoutEntry = max(entry, cutoutBias);
            if (!cutoutRegionCertifiedEmpty(origin, direction, cutoutEntry, exit, cutoutSummaryCurrent)) {
                transmission *= blockCutoutTransmission(origin, direction, cutoutEntry, exit, work, flags);
            }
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
            flags = directTraceGeometryFlags(from, fromMaterial, fromGeometry, wide);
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
                flags = directTraceGeometryFlags(to, toMaterial, toGeometry, wide);
                if (flags != 0u) return RayResult(vec3(0.0), flags);
                if (toGeometry == directBakedCube || (toGeometry != directBakedMesh
                        && !materialFaceOpen(toMaterial, faces[axis] ^ 1))) return RayResult(vec3(0.0), 0u);
                if (toGeometry == directBakedMesh && any(notEqual(to, entered))) {
                    bool blocked;
                    traceDirectBakedFaces(to, origin, direction, exit, min(cellEventUpperTime(time), 1.0), crossed | bit,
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
        entry = exit;
        entryAxes = cellEventMask(equal(next, vec3(time)));
        // A terminal tie cannot cross a plane beyond an axis already in its endpoint cell.
        next = mix(next + delta * vec3(crossedAxes), vec3(1e10), equal(cell, source));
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
    float radius = materialEmitterRange(material);
    if (dot(farthest, farthest) >= radius * radius * (1.0 - 16.0 / 16777216.0)
            || dot(geometricNormal, delta) <= 0.5 * dot(abs(geometricNormal), vec3(1.0))) return false;

    int index = lpvLightSourceBit(cell);
    uint sources = lpvLightSourceMask(lpvLightBinRow(lpvLightBin(cell)), index / 32, false);
    if ((sources & (1u << uint(index & 31))) == 0u) return false;
    // The raw index keeps replaced proxies, which near direct light does not evaluate as terrain.
    int lanternCount = veiledLanternCount();
    return lanternCount >= 0 && !veiledLanternReplacesProxy(cell, lanternCount);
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

bool directSourceSupportExcluded(vec3 lower, vec3 upper, vec3 origin, vec3 normal, float radius) {
    vec3 nearest = clamp(origin, lower, upper) - origin;
    float radiusSquared = radius * radius;
    // Include roundoff in both the support distance and the per-source distance comparison.
    float radiusAllowance = (16.0 / 16777216.0) * radiusSquared;
    return dot(nearest, nearest) > radiusSquared + radiusAllowance
        || directSourceBehindReceiver(lower, upper, origin, normal, 2.0);
}

bool directSourceBinExcluded(ivec3 bin, vec3 origin, vec3 normal) {
    vec3 lower = vec3(lpvLightSourceCell(bin, 0));
    const float padding = 2.0 * bakedEmitterFaceOffset;
    return directSourceSupportExcluded(lower - padding, lower + float(lpvLightBinSize) + padding,
        origin, normal, directMaxEmitterRange);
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
                // Include face displacement and roundoff when the baked bounds are translated into LPV cells.
                const float padding = 2.0 * bakedEmitterFaceOffset;
                if (directSourceSupportExcluded(vec3(cell) + lower - padding, vec3(cell) + upper + padding,
                        origin, normal, materialEmitterRange(material))) continue;
#ifdef DIRECT_STATUS_WRITE
                return directIncompleteRay;
#else
                return directUnsupportedEmitter;
#endif
            }
        }
    }
    return 0u;
}

const float directMinNormal = 1.17549435e-38;

bool veiledValidDiffuseNumber(vec3 value) {
    return !any(isnan(value)) && !any(isinf(value)) && all(greaterThanEqual(value, vec3(0.0)));
}

float veiledDirectReceiverCosine(vec3 normal, vec3 direction) {
    VEILED_DIRECT_PRECISE vec3 projected = normal * direction;
    VEILED_DIRECT_PRECISE float cosine = (projected.x + projected.y) + projected.z;
    return cosine;
}

vec3 veiledDirectRoundDown(vec3 value) {
    uvec3 bits = max(floatBitsToUint(value), uvec3(1u));
    return mix(uintBitsToFloat(bits - 1u), vec3(0.0), lessThanEqual(value, vec3(directMinNormal)));
}

vec3 veiledDirectRoundUp(vec3 value) {
    vec3 rounded = max(uintBitsToFloat(floatBitsToUint(value) + 1u), vec3(directMinNormal));
    return mix(rounded, value, not(lessThanEqual(value, vec3(3.402823466e38))));
}

vec3 veiledDirectUpperProduct(vec3 a, vec3 b) {
    uvec3 aBits = floatBitsToUint(a) & uvec3(0x7fffffffu);
    uvec3 bBits = floatBitsToUint(b) & uvec3(0x7fffffffu);
    uvec3 minNormal = uvec3(floatBitsToUint(directMinNormal));
    // Pad nonzero subnormal inputs before multiplication so a driver can flush them safely.
    VEILED_DIRECT_PRECISE vec3 product = uintBitsToFloat(max(aBits, minNormal)) * uintBitsToFloat(max(bBits, minNormal));
    return mix(veiledDirectRoundUp(product), vec3(0.0), equal(min(aBits, bBits), uvec3(0u)));
}

void veiledAddUnresolvedDiffuse(DirectLightSample lightSample, DirectLightReceiver surface,
        inout DirectLightingResult result) {
#ifdef VEILED_DIRECT_PRECISE_BOUNDS
    if (!result.diffuseUpperKnown) return;
    float cosine = veiledDirectReceiverCosine(surface.shadingNormal, lightSample.directionToSource);
    if (!veiledValidDiffuseNumber(lightSample.incidentWeight) || isnan(cosine) || isinf(cosine)) {
        result.diffuseUpperKnown = false;
        return;
    }

    vec3 bound = veiledDirectUpperProduct(lightSample.incidentWeight, vec3(max(cosine, 0.0)));
    precise vec3 total = result.unresolvedDiffuseUpper + bound;
    result.unresolvedDiffuseUpper = mix(veiledDirectRoundUp(total), result.unresolvedDiffuseUpper, equal(bound, vec3(0.0)));
    result.diffuseUpperKnown = veiledValidDiffuseNumber(result.unresolvedDiffuseUpper);
#endif
}

bool veiledBoundedDiffuse(DirectLightingResult result, out vec3 lower) {
    lower = vec3(0.0);
#ifdef VEILED_DIRECT_PRECISE_BOUNDS
    vec3 budget = vec3(uintBitsToFloat(VEILED_DIRECT_DIFFUSE_ERROR_BUDGET_BITS));
    if (!result.diffuseUpperKnown || !veiledValidDiffuseNumber(result.irradiance)
            || !veiledValidDiffuseNumber(result.unresolvedDiffuseUpper) || !veiledValidDiffuseNumber(budget)
            || (result.flags & directInvalidNumeric) != 0u) return false;

    // Two unit roundoffs per term cover the FP32 sum of at most 512 represented nonnegative weights.
    float steps = float(result.resolvedDiffuseTerms + 1);
    vec3 relative = veiledDirectUpperProduct(result.irradiance, vec3(steps * (1.0 / 8388608.0)));
    precise vec3 rounding = relative + steps * (2.0 * directMinNormal);
    vec3 roundingUpper = veiledDirectRoundUp(rounding);
    precise vec3 reduced = max(result.irradiance - roundingUpper, vec3(0.0));
    lower = veiledDirectRoundDown(reduced);
    precise vec3 reduction = result.irradiance - lower;
    precise vec3 resolvedError = roundingUpper + veiledDirectRoundUp(reduction);
    precise vec3 total = result.unresolvedDiffuseUpper + veiledDirectRoundUp(resolvedError);
    return all(lessThanEqual(veiledDirectRoundUp(total), budget));
#else
    return false;
#endif
}

DirectLightSample veiledSampleDirectEmitter(vec3 origin, vec3 point, ivec3 cell, uint receiver,
        ivec3 source, uint emitter, vec3 emitterRadiance, float radius, bool hasCutouts, bool wide, inout int work) {
    VEILED_DIRECT_PRECISE vec3 segment = point - origin;
    VEILED_DIRECT_PRECISE float distanceSquared = dot(segment, segment);
    DirectLightSample lightSample = DirectLightSample(vec3(0.0), sqrt(distanceSquared), vec3(0.0), 0u);
    if (isnan(distanceSquared) || isinf(distanceSquared)) {
        lightSample.flags = directInvalidNumeric;
        lightSample.incidentWeight = vec3(-1.0);
        return lightSample;
    }
    VEILED_DIRECT_PRECISE float radiusSquared = radius * radius;
    if (distanceSquared <= 0.0 || distanceSquared >= radiusSquared) return lightSample;
    lightSample.directionToSource = segment / lightSample.distance;

    RayResult ray = traceMaterialSegment(origin, segment, cell, receiver, source, emitter, hasCutouts, wide, work);
    lightSample.flags = ray.flags;
    if (ray.flags == directWorkExhausted) recordDirectWorkLimit(directLimitTerrain);
    // With the same FP32 falloff, unit transmission bounds every supported material path.
    VEILED_DIRECT_PRECISE float window = 1.0 - distanceSquared / radiusSquared;
    VEILED_DIRECT_PRECISE float falloff = window * window / (1.0 + 3.0 * distanceSquared);
    vec3 transmission = ray.flags == 0u ? ray.transmission : vec3(1.0);
    VEILED_DIRECT_PRECISE vec3 incidentWeight = veiledPi * emitterRadiance * transmission * falloff;
    lightSample.incidentWeight = incidentWeight;
    return lightSample;
}

void veiledAccumulateDirectSample(DirectLightSample lightSample, DirectLightReceiver surface,
        bool exactVisibility, inout DirectLightingResult result) {
    float projection = veiledDirectReceiverCosine(surface.shadingNormal, lightSample.directionToSource);
    float cosine = max(projection, 0.0);
    VEILED_DIRECT_PRECISE vec3 weight = lightSample.incidentWeight * cosine;
    if (isnan(projection) || isinf(projection) || !veiledValidDiffuseNumber(weight)) {
        result.flags |= directInvalidNumeric;
        return;
    }
    if (exactVisibility) {
        VEILED_DIRECT_PRECISE vec3 sum = result.irradiance + weight;
        result.irradiance = sum;
#ifdef VEILED_DIRECT_PRECISE_BOUNDS
        result.resolvedDiffuseTerms++;
#endif
    } else {
        veiledAddUnresolvedDiffuse(lightSample, surface, result);
        result.actorFallbackIrradiance += weight;
    }
#ifdef VEILED_SURFACE_RECEIVER
    if (surface.material.kind != 0 && cosine > 0.0) {
        bool valid;
        vec3 brdf = veiledGgxBrdf(surface.material, surface.shadingNormal, surface.outgoing, lightSample.directionToSource, valid);
        if (!valid) result.flags |= directInvalidNumeric;
        else if (exactVisibility) result.specularRadiance += brdf * weight;
        else result.actorFallbackSpecular += brdf * weight;
    }
#endif
}

#ifdef VEILED_ACTOR_BLOCKERS
#include "/lib/lpv/actor_shadow.glsl"
#endif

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
    // Receivers inside the support take the projection's limit at its surface, just short of the receiver.
    if (exit >= 1.0) return receiver - segment * (faceOffset / distance);
    float offset = min(faceOffset, 0.5 * (1.0 - exit) * distance);
    return start + segment * (exit + offset / distance);
}

struct FiniteEmitter {
    vec3 center;
    vec3 halfExtent;
    vec3 spread;
    float faceOffset;
    bool box;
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
    geometry = FiniteEmitter(center, halfExtent, spread, faceOffset, box);
    return 0u;
}

// Each stratum is one xz quadrant of the emitter extent, so jittered samples cover every point of the source.
vec3 jitteredEmitterPoint(FiniteEmitter geometry, int stratum, vec3 offset) {
    vec3 extent = geometry.box ? geometry.halfExtent : geometry.spread;
    vec3 side = vec3((stratum & 1) == 0 ? -1.0 : 1.0, 2.0 * offset.y - 1.0, (stratum & 2) == 0 ? -1.0 : 1.0);
    return geometry.center + extent * side * vec3(offset.x, 1.0, offset.z);
}

bool directTerrainSamplePoint(FiniteEmitter geometry, ivec3 source, vec3 origin, int index, bool jittered, vec3 offset,
        out vec3 point) {
    point = jittered ? jitteredEmitterPoint(geometry, index, offset) : softenedEmitterPoint(geometry.center, geometry.spread, index);
    if (geometry.box) {
        if (all(equal(point, origin))) return false;
        point = softenedBoxEmitterPoint(geometry.center, geometry.halfExtent, point, origin, geometry.faceOffset);
    }
    point = clamp(point, vec3(source), vec3(source) + 1.0 - bakedEmitterFaceOffset);
    return true;
}

const int directSourceBudget = int(VEILED_LPV_DIRECT_CANDIDATE_LIMIT);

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
        if (lightSourceBinOutsideReach(bins.bin, origin, origin)) continue;
        // Unknown or unsupported cells outside this receiver's possible influence cannot change its result.
        if (directSourceBinExcluded(bins.bin, origin, normal)) continue;
        bins.row = lpvLightBinRow(bins.bin);
        bins.flags = lpvLightSourceFlags(bins.row);
        if (bins.flags != 0u) return false;
        bins.flags = directSourceUncertainty(bins.bin, bins.row, origin, normal, uncertaintyWork);
        if (bins.flags != 0u) return false;
        bins.group = 0;
    }

    int bit = lpvFirstLightSourceBit(bins.mask);
    bins.mask &= bins.mask - 1u;
    source = lpvLightSourceCell(bins.bin, bins.word * 32 + bit);
    return true;
}

struct DirectSourceSelection {
    DirectSourceBins bins;
    bool listed;
    uint listOffset;
    uint listCount;
    uint terrainIndex;
    int uncertaintyWork;
    int lanternIndex;
    int lanternCount;
    bool terrain;
    uint flags;
};

struct DirectSource {
    ivec3 cell;
    vec3 point;
    vec3 emitted;
    uint material;
    float radius;
};

bool nextDirectSource(inout DirectSourceSelection selection, vec3 origin, vec3 normal, out DirectSource source) {
    while (selection.terrain) {
        bool found;
        if (selection.listed) {
            found = selection.terrainIndex < selection.listCount;
            if (found) source.cell = receiverListSource(selection.listOffset, selection.terrainIndex++);
        } else {
            found = nextDirectBinSource(selection.bins, origin, normal, selection.uncertaintyWork, source.cell);
        }
        if (!found) {
            selection.flags = selection.bins.flags;
            if (selection.flags != 0u) return false;
            selection.terrain = false;
            break;
        }
        vec3 lower = vec3(source.cell);
        if (directSourceSupportExcluded(lower, lower + 1.0, origin, normal, directMaxEmitterRange)) continue;
        if (!opticalCellKnown(source.cell)) {
            selection.flags = directGenerationMismatch;
            return false;
        }
        source.material = opticalMaterial(source.cell);
        source.radius = materialEmitterRange(source.material);
        if (source.radius < directMaxEmitterRange
                && directSourceSupportExcluded(lower, lower + 1.0, origin, normal, source.radius)) continue;
        // The raw index keeps analytic replacement proxies; the descriptor must be valid before it can reject one.
        if (selection.lanternCount < 0) {
            selection.flags = directGenerationMismatch;
            return false;
        }
        if (veiledLanternReplacesProxy(source.cell, selection.lanternCount)) continue;
        return true;
    }
    if (selection.lanternCount < 0) {
        selection.flags = directGenerationMismatch;
        return false;
    }

    while (selection.lanternIndex < selection.lanternCount) {
        int index = selection.lanternIndex++;
        ivec4 group = veiledLanternGroup(index);
        vec4 lantern = veiledLanternSource(index);
        source.point = lpvPosition(lantern.xyz);
        vec3 offset = source.point - origin;
        source.radius = opticalAnalyticLanternRange;
        if (dot(offset, offset) >= source.radius * source.radius || dot(normal, offset) <= 0.0) continue;
        if (!veiledLanternAdmitted(group, selection.lanternCount)) {
            // Unknown lantern proxies can be outside the accepted terrain bins.
            if (veiledLanternEvidenceMissing(group, selection.lanternCount)) {
                selection.flags = directMissingBaseline;
                return false;
            }
            continue;
        }
        source.cell = ivec3(floor(source.point));
        source.material = opticalMaterial(source.cell);
        source.emitted = veiledLanternHasProxy(group.xyz)
            ? lantern.w * materialEmission(opticalMaterial(group.xyz - cameraPositionInt + lpvSize / 2))
            : vec3(3.6 * lantern.w);
        return true;
    }
    return false;
}

const int directPrimaryActorScope = -1;
const int directNoActorScope = -2;
// Rays that cannot resolve local geometry keep their unshadowed light instead of discarding every source.
const uint directApproximateRayFlags = directMissingBaseline | directUnsupportedTopology | directWorkExhausted;

DirectLightingResult evaluateDirectLighting(vec3 receiver, DirectLightReceiver surface, int actorScope,
        DirectSamplingPolicy sampling) {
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

    ivec3 first = lpvLightBin(ivec3(floor(origin - directDiscoveryRadius)));
    ivec3 last = lpvLightBin(ivec3(floor(origin + directDiscoveryRadius)));
    int candidates = 0;
    int geometryWork = int(VEILED_LPV_DIRECT_GEOMETRY_WORK_LIMIT);
    bool hasCutouts = readDirectStatus(directCutoutDependency) != 0u;
    DirectLightingResult direct = veiledDirectLightSum();
    uint listOffset, listCount;
    bool listed = receiverSourceList(origin, listOffset, listCount);
    DirectSourceBins bins = DirectSourceBins(first, last, first - ivec3(1, 0, 0), 0,
        lpvLightSourceOccupancyWords, 0, 0u, 0u, 0u);
    DirectSourceSelection selection = DirectSourceSelection(bins, listed, listOffset, listCount,
        0u, directSourceBudget, 0, veiledLanternCount(), true, 0u);
    DirectSource candidate;
    // The region list bounds the receiver's terrain sources from above without walking them.
    int sourceEstimate = listed ? int(listCount) : 0;
#ifdef VEILED_ACTOR_BLOCKERS
    vec3 actorOrigin = playerFromLpv(origin);
    bool actorReady = veiledTraceSceneReady && veiledActorTextureMatches();
    bool actorShadows = veiledSceneIncludesActors && actorScope != directNoActorScope
        && (!actorReady || any(notEqual(veiledActorTexel(0, 0).xy, uvec2(0u))));
    int actorWork = actorReady && actorShadows ? veiledActorQueryWork(actorScope) : 0;
    if (actorWork > 0 && !listed) {
        DirectSourceSelection countSelection = selection;
        while (nextDirectSource(countSelection, origin, surface.geometricNormal, candidate)) {
            if (++sourceEstimate > directSourceBudget) break;
        }
    }
#endif
    bool jittered = sampling.seed != 0u;
    int terrainSamples = veiledDirectEmitterSampleCount(sampling, length(receiver), sourceEstimate);
#ifdef VEILED_ACTOR_BLOCKERS
    // Actor work is pooled so rays that miss every actor bound leave their share to later samples.
    const int actorSampleFloor = 24;
    int actorSamplesLeft = max(sourceEstimate, 1) * terrainSamples;
#endif
    while (nextDirectSource(selection, origin, surface.geometricNormal, candidate)) {
        if (++candidates > directSourceBudget) {
            recordDirectWorkLimit(directLimitSources);
            return veiledUnboundedDirectLight(direct, directWorkExhausted);
        }
        bool terrain = selection.terrain;
        FiniteEmitter geometry;
        vec3 emitted;
        if (terrain) {
            uint emitterFlags = finiteEmitterGeometry(origin, candidate.cell, candidate.material, geometry);
            if (emitterFlags != 0u) return veiledUnboundedDirectLight(direct, emitterFlags);
            emitted = materialEmission(candidate.material) / float(terrainSamples);
        } else {
            emitted = candidate.emitted;
        }

        int samples = terrain ? terrainSamples : 1;
        for (int sampleIndex = 0; sampleIndex < samples; sampleIndex++) {
#ifdef VEILED_ACTOR_BLOCKERS
            int actorRemaining = max(actorSamplesLeft--, 1);
#endif
            vec3 point;
            if (terrain) {
                uvec4 key = veiledTerrainEmitterKey(candidate.cell, candidate.material);
                int pointIndex = veiledDirectQuadraturePoint(sampling, key, sampleIndex, samples);
                vec3 offset = jittered ? veiledDirectStratumOffset(sampling, key, sampleIndex) : vec3(0.0);
                if (!directTerrainSamplePoint(geometry, candidate.cell, origin, pointIndex, jittered, offset, point)) continue;
                if (dot(surface.geometricNormal, point - origin) <= 0.0) continue;
            } else {
                point = candidate.point;
            }
            DirectLightSample lightSample = veiledSampleDirectEmitter(origin, point, cell, material, candidate.cell,
                candidate.material, emitted, candidate.radius, hasCutouts, false, geometryWork);
            if (lightSample.flags != 0u) {
#ifdef DIRECT_STATUS_WRITE
                return veiledUnboundedDirectLight(direct, lightSample.flags);
#else
                if ((lightSample.flags & ~directApproximateRayFlags) == 0u) {
                    direct.approximateFlags |= lightSample.flags;
                    veiledAccumulateDirectSample(lightSample, surface, false, direct);
                } else {
                    direct.flags |= lightSample.flags;
                    veiledAddUnresolvedDiffuse(lightSample, surface, direct);
                }
                continue;
#endif
            }
#ifdef VEILED_ACTOR_BLOCKERS
            if (actorShadows) {
                int sampleWork = min(actorWork, max(actorWork / actorRemaining, actorSampleFloor));
                int granted = sampleWork;
                bool historyEligible = actorScope == directPrimaryActorScope && veiledActorShadowHistoryStable && !hasCutouts;
                veiledResolveActorShadow(actorOrigin, lightSample, surface, historyEligible, sampleWork, direct);
                actorWork -= granted - sampleWork;
            } else
#endif
            {
                veiledAccumulateDirectSample(lightSample, surface, true, direct);
            }
            if ((direct.flags & directInvalidNumeric) != 0u) return veiledUnboundedDirectLight(direct, directInvalidNumeric);
        }
    }
    if (selection.flags != 0u) return veiledUnboundedDirectLight(direct, selection.flags);
    if (!veiledValidDiffuseNumber(direct.irradiance + direct.actorFallbackIrradiance)
            || !veiledValidDiffuseNumber(direct.specularRadiance + direct.actorFallbackSpecular)) {
        return veiledUnboundedDirectLight(direct, directInvalidNumeric);
    }
    return direct;
}

#undef VEILED_DIRECT_PRECISE

#endif
