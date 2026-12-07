#ifdef VEILED_WIDE_LOCAL_LIGHTS_ACTIVE
#define DIRECT_STATUS_WRITE
#include "/lib/atmosphere.glsl"
#include "/lib/lpv/wide_publication.glsl"
#include "/lib/lpv/optical_changes.glsl"
#include "/lib/lpv/block_shadow.glsl"

layout(local_size_x = 4, local_size_y = 4, local_size_z = 4) in;
layout(rgba32f) uniform image3D veiledLightingData;

// Dense reference evaluation of one cell; the sparse walk must reach the same result for every indexed source.
bool traceWideSource(vec3 origin, ivec3 cell, ivec3 source, inout int candidates, inout int geometryWork,
        inout vec3 response[wideDirections]) {
    vec3 lower = vec3(source);
    if (directSourceSupportExcluded(lower, lower + 1.0, origin, vec3(0.0), directDiscoveryRadius)) return true;
    if (!wideOpticalCellKnown(source)) return false;

    uint data = opticalMaterialData(source);
    uint material = opticalMaterialFromData(data);
    if ((data >> VEILED_SCENE_EMISSION_SHIFT) == 0u && materialEmissionLevel(material) == 0u) return true;
    if (materialEmitterKind(material) != OPTICAL_EMITTER_QUADRATURE) return false;

    float radius = materialEmitterRange(material);
    if (directSourceSupportExcluded(lower, lower + 1.0, origin, vec3(0.0), radius)) return true;
    if (++candidates > directSourceBudget) return false;

    FiniteEmitter emitter;
    if (finiteEmitterGeometry(origin, source, material, emitter) != 0u) return false;
    vec3 power = materialEmission(material) * 0.25;
    for (int sampleIndex = 0; sampleIndex < 4; ++sampleIndex) {
        vec3 point;
        if (!directTerrainSamplePoint(emitter, source, origin, sampleIndex, false, vec3(0.0), point)) continue;
        DirectLightSample incident = veiledSampleDirectEmitter(origin, point, cell, 0u,
            source, material, power, radius, false, true, geometryWork);
        if (incident.flags != 0u || !veiledValidDiffuseNumber(incident.incidentWeight)) return false;
        vec3 energy = incident.incidentWeight / veiledPi;
        for (int axis = 0; axis < 3; ++axis) {
            float cosine = incident.directionToSource[axis];
            response[2 * axis + int(cosine < 0.0)] += abs(cosine) * energy;
        }
    }
    return true;
}

bool traceWideCells(vec3 origin, ivec3 cell, ivec3 first, ivec3 last, inout int candidates,
        inout int geometryWork, inout vec3 response[wideDirections]) {
    for (int z = first.z; z <= last.z; ++z) {
        for (int y = first.y; y <= last.y; ++y) {
            for (int x = first.x; x <= last.x; ++x) {
                if (!traceWideSource(origin, cell, ivec3(x, y, z), candidates, geometryWork, response)) return false;
            }
        }
    }
    return true;
}

// A bin can be walked sparsely only when it is current and holds no missing, unsupported or uncertain cells.
bool wideSourceBinCertified(ivec3 bin, int row) {
    if (!lpvLightBinMatches(bin, row) || lpvLightSourceDomainFlags(row) != 0u) return false;
    for (int group = 0; group < lpvLightSourceOccupancyWords; ++group) {
        if (lpvLightSourceOccupancy(row, group, true) != 0u) return false;
    }
    return true;
}

bool traceWideProbe(vec3 origin, out vec3 response[wideDirections]) {
    for (int direction = 0; direction < wideDirections; ++direction) response[direction] = vec3(0.0);

    ivec3 cell = ivec3(floor(origin));
    if (!wideOpticalCellKnown(cell) || (opticalSceneCell(cell) & VEILED_SCENE_EMPTY) == 0u) return false;

    ivec3 first = ivec3(floor(origin - directDiscoveryRadius));
    ivec3 last = ivec3(floor(origin + directDiscoveryRadius));
    int geometryWork = int(VEILED_LPV_DIRECT_GEOMETRY_WORK_LIMIT);
    int candidates = 0;
#ifdef VEILED_WIDE_DENSE_REFERENCE
    return traceWideCells(origin, cell, first, last, candidates, geometryWork, response);
#else
    if (!lpvLightSourceDomainInside(first) || !lpvLightSourceDomainInside(last)) {
        return traceWideCells(origin, cell, first, last, candidates, geometryWork, response);
    }

    ivec3 firstBin = lpvLightBin(first);
    ivec3 lastBin = lpvLightBin(last);
    for (int z = firstBin.z; z <= lastBin.z; ++z) {
        for (int y = firstBin.y; y <= lastBin.y; ++y) {
            for (int x = firstBin.x; x <= lastBin.x; ++x) {
                ivec3 bin = ivec3(x, y, z);
                if (lightSourceBinOutsideReach(bin, origin, origin)) continue;
                int row = lpvLightBinRow(bin);
                if (!wideSourceBinCertified(bin, row)) {
                    ivec3 binFirst = lpvLightSourceCell(bin, 0);
                    if (!traceWideCells(origin, cell, max(first, binFirst), min(last, binFirst + lpvLightBinSize - 1),
                            candidates, geometryWork, response)) return false;
                    continue;
                }
                for (int group = 0; group < lpvLightSourceOccupancyWords; ++group) {
                    uint occupied = lpvLightSourceOccupancy(row, group, false);
                    while (occupied != 0u) {
                        int word = group * 32 + lpvFirstLightSourceBit(occupied);
                        occupied &= occupied - 1u;
                        if (word >= lpvLightSourceWords) return false;
                        uint mask = lpvLightSourceMask(row, word, false);
                        while (mask != 0u) {
                            int bit = lpvFirstLightSourceBit(mask);
                            mask &= mask - 1u;
                            ivec3 source = lpvLightSourceCell(bin, word * 32 + bit);
                            if (any(lessThan(source, first)) || any(greaterThan(source, last))) continue;
                            if (!traceWideSource(origin, cell, source, candidates, geometryWork, response)) return false;
                        }
                    }
                }
            }
        }
    }
    return true;
#endif
}

const int wideProbeGuard = int(VEILED_LPV_DIRECT_SUPPORT_HALO) + 1;

bool wideProbeSupportInside(ivec3 center, ivec3 anchor) {
    const int extent = LPV_SIZE + int(VEILED_WIDE_LOCAL_CAPTURE_EXTRA);
    return all(greaterThanEqual(center - wideProbeGuard, anchor - extent / 2))
        && all(lessThan(center + wideProbeGuard, anchor + extent / 2));
}

bool wideProbeRetained(int level, ivec3 probe, ivec3 center) {
    int prior = wideDescriptorRow(frameCounter - 1);
    if (!lightingIdentityMatches(prior, frameCounter - 1)) return false;

    ivec3 previousAnchor = lightingPublicationOrigin(prior);
    if (!wideProbeSupportInside(center, previousAnchor)) return false;

    ivec3 previousFirst = wideFirstProbe(level, previousAnchor);
    if (any(lessThan(probe, previousFirst))
            || any(greaterThanEqual(probe, previousFirst + wideExtents[level]))) return false;

    uint previousGeneration = readLightingStatus(prior, directSceneGeneration);
    uint generation = uint(veiledOpticalHistoryGeneration);
    if (generation != previousGeneration
            && (generation != previousGeneration + 1u || opticalBoundsChanged(center - wideProbeGuard, center + wideProbeGuard))) return false;

    return imageLoad(veiledLightingData, wideProbeAddress(level, probe, 0)).a != 0.0
        && all(equal(vec3(probe), vec3(imageLoad(veiledLightingData, wideProbeAddress(level, probe, 1)).a,
            imageLoad(veiledLightingData, wideProbeAddress(level, probe, 2)).a,
            imageLoad(veiledLightingData, wideProbeAddress(level, probe, 3)).a)));
}

void main() {
    if (!veiledInteractiveView || !directScenePublished(frameCounter)) return;

    ivec3 slot = ivec3(gl_GlobalInvocationID);
    for (int level = 0; level < 2; ++level) {
        if (any(greaterThanEqual(slot, ivec3(wideExtents[level])))) continue;

        ivec3 probe = wideFirstProbe(level, cameraPositionInt) + slot;
        ivec3 center = probe * wideScales[level];
        if (wideProbeSupportInside(center, cameraPositionInt) && wideProbeRetained(level, probe, center)) continue;

        vec3 fromCamera = vec3(center - cameraPositionInt) - cameraPositionFract;
        vec3 forward = -gbufferModelViewInverse[2].xyz;
        bool visible = dot(fromCamera, forward) >= 0.5 * length(fromCamera);
        uint phaseMask = visible ? 7u : 15u;
        uint phase = (uint(probe.x) ^ uint(probe.y) ^ uint(probe.z)) & phaseMask;
        if (phase != (uint(frameCounter) & phaseMask) || !wideProbeSupportInside(center, cameraPositionInt)) {
            imageStore(veiledLightingData, wideProbeAddress(level, probe, 0), vec4(0.0));
            continue;
        }

        vec3 local = vec3(center - lpvLightWorldOrigin()) + 0.5;
        vec3 response[wideDirections];
        bool valid = traceWideProbe(local, response);
        for (int direction = 0; direction < wideDirections; ++direction) {
            float identity = direction == 0 ? (valid ? 1.0 : -1.0) : (direction <= 3 ? float(probe[direction - 1]) : 0.0);
            imageStore(veiledLightingData, wideProbeAddress(level, probe, direction),
                vec4(valid ? response[direction] : vec3(0.0), identity));
        }
    }
}
#endif
