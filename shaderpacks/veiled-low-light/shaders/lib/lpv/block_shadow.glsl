#ifndef VEILED_LPV_BLOCK_SHADOW_GLSL
#define VEILED_LPV_BLOCK_SHADOW_GLSL

#include "/lib/lpv/current_material.glsl"
#include "/lib/lpv/direct_status.glsl"
#include "/lib/lpv/light_sources.glsl"
#include "/lib/lpv/secondary_domain.glsl"
#include "/lib/lpv/cutout_shadow.glsl"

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

RayResult traceMaterialSegment(vec3 origin, vec3 direction, ivec3 cell, uint material, ivec3 source, uint sourceMaterial) {
    float cutoutBias = 0.06 / max(length(direction), 1e-6);
    if (all(equal(cell, source))) {
        return RayResult(vec3(blockCutoutTransmission(origin, direction, cutoutBias, 1.0)), true);
    }

    ivec3 stepCell = ivec3(sign(direction));
    ivec3 faces = ivec3(0, 2, 4) + ivec3(lessThan(stepCell, ivec3(0)));
    vec3 delta = 1.0 / max(abs(direction), vec3(1e-7));
    vec3 boundary = vec3(cell) + vec3(greaterThan(stepCell, ivec3(0)));
    vec3 next = mix(abs(boundary - origin) * delta, vec3(1e10), equal(stepCell, ivec3(0)));
    vec3 transmission = vec3(1.0);
    float entry = cutoutBias;

    for (int i = 0; i < 16; ++i) {
        float time = min(next.x, min(next.y, next.z));
        transmission *= blockCutoutTransmission(origin, direction, entry, time);
        if (all(equal(transmission, vec3(0.0)))) return RayResult(transmission, true);
        ivec3 tied = ivec3(lessThanEqual(next, vec3(time + 1e-6)));
        int mask = tied.x + 2 * tied.y + 4 * tied.z;
        ivec3 entered = cell + stepCell * tied;
        bool atSource = all(equal(entered, source));
        if (!opticalCellKnown(entered)) return RayResult(vec3(0.0), false);
        uint enteredMaterial = atSource ? sourceMaterial : sampledMaterial(entered);

        // A tied crossing must stay open for every ordering of the crossed faces.
        for (int crossed = 0; crossed != mask; crossed = (crossed - mask) & mask) {
            ivec3 from = cell + stepCell * blockRayAxes(crossed);
            if (!opticalCellKnown(from)) return RayResult(vec3(0.0), false);
            uint fromMaterial = crossed == 0 ? material : sampledMaterial(from);
            for (int axis = 0; axis < 3; ++axis) {
                int bit = 1 << axis;
                if (((mask ^ crossed) & bit) == 0) continue;
                if (!materialFaceOpen(fromMaterial, faces[axis])) return RayResult(vec3(0.0), true);

                bool entersEnd = (crossed | bit) == mask;
                if (entersEnd && atSource) continue;
                ivec3 to = from;
                to[axis] += stepCell[axis];
                if (!opticalCellKnown(to)) return RayResult(vec3(0.0), false);
                uint toMaterial = entersEnd ? enteredMaterial : sampledMaterial(to);
                if (!materialFaceOpen(toMaterial, faces[axis] ^ 1)) return RayResult(vec3(0.0), true);
            }
        }

        if (atSource) {
            if (materialFaces(enteredMaterial) != 63u) {
                transmission *= blockCutoutTransmission(origin, direction, max(time, cutoutBias), 1.0);
            }
            return RayResult(transmission, true);
        }

        transmission *= materialTransmission(enteredMaterial);
        material = enteredMaterial;
        cell = entered;
        entry = max(time, cutoutBias);
        next += delta * vec3(tied);
    }

    return RayResult(vec3(0.0), false);
}

DirectResult evaluateDirectIrradiance(vec3 receiver, vec3 normal) {
    DirectResult incomplete = DirectResult(vec3(0.0), false);
    if (!opticalBaselineDescriptorMatches() || readDirectStatus(directSourceFlags) != 0u
            || directCoverageMargin(receiver) < 0.0 || dot(normal, normal) <= 1e-8) return incomplete;

    vec3 origin = lpvPosition(receiver);
    ivec3 cell = ivec3(floor(origin));
    if (!opticalCellKnown(cell)) return incomplete;
    uint material = sampledMaterial(cell);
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
                    uint sourceMaterial = sampledMaterial(source);
                    vec3 toLight = vec3(source) + vec3(0.5, materialSourceHeight(sourceMaterial), 0.5) - origin;
                    float distanceSquared = dot(toLight, toLight);
                    if (distanceSquared >= directRadius * directRadius) continue;
                    float facing = max(0.0, dot(normal, toLight * inversesqrt(max(distanceSquared, 1e-6))));
                    if (facing == 0.0) continue;

                    RayResult ray = traceMaterialSegment(origin, toLight, cell, material, source, sourceMaterial);
                    if (!ray.complete) return incomplete;
                    float window = 1.0 - distanceSquared / (directRadius * directRadius);
                    float falloff = window * window / (1.0 + 3.0 * distanceSquared);
                    direct += materialEmission(sourceMaterial) * ray.transmission * (facing * falloff);
                }
            }
        }
    }
    if (any(isnan(direct)) || any(isinf(direct))) return incomplete;
    return DirectResult(direct, true);
}

#endif
