#ifndef VEILED_LPV_CUTOUT_SHADOW_GLSL
#define VEILED_LPV_CUTOUT_SHADOW_GLSL

#include "/lib/lpv/cutout_data.glsl"
#include "/lib/lpv/direct_status.glsl"
#include "/lib/lpv/material.glsl"
#include "/lib/scene/block_atlas.glsl"
#include "/lib/optics/coverage.glsl"

uniform usampler3D veiledCutoutsTex;

bool blockCutoutCovers(vec3 hit, bool mirror, ivec2 texelMin, ivec2 texelMax, ivec2 atlasSize) {
    float u = hit.x / (2.0 * cutoutHalfWidth) + 0.5;
    vec2 uv = vec2(mirror ? 1.0 - u : u, 1.0 - hit.y);
    vec2 texel = clamp(mix(vec2(texelMin), vec2(texelMax), uv), vec2(texelMin) + 0.5, vec2(texelMax) - 0.5);
    return veiledCoveredByCutout(textureLod(veiledBlockAtlas, texel / vec2(atlasSize), 0.0).a, veiledTerrainCutout);
}

bool blockCutoutRecordUsable(ivec3 cell) {
    uvec4 record = texelFetch(veiledCutoutsTex, cell, 0);
    if (record.w == 0u) return false;
    vec2 atlasSize = vec2(textureSize(veiledBlockAtlas, 0));
    ivec2 texelMin = ivec2(round(unpackCutoutPair(record.y) * atlasSize));
    ivec2 texelMax = ivec2(round(unpackCutoutPair(record.z) * atlasSize));
    return all(greaterThanEqual(texelMax - texelMin, ivec2(2)));
}

float blockCutoutTransmission(ivec3 cell, vec3 origin, vec3 direction, float entry, float exit, inout int work) {
    uvec4 record = texelFetch(veiledCutoutsTex, cell, 0);
    if (record.w == 0u) return 1.0;

    ivec2 atlasSize = textureSize(veiledBlockAtlas, 0);
    ivec2 texelMin = clamp(ivec2(round(unpackCutoutPair(record.y) * vec2(atlasSize))), ivec2(0), atlasSize);
    ivec2 texelMax = clamp(ivec2(round(unpackCutoutPair(record.z) * vec2(atlasSize))), ivec2(0), atlasSize);
    if (any(lessThan(texelMax - texelMin, ivec2(2)))) return 1.0;

    vec2 center = unpackCutoutPair(record.x);
    float bottom = uintBitsToFloat(record.w - 1u);
    vec3 localOrigin = origin - vec3(cell) - vec3(center.x, bottom, center.y);
    for (int diagonal = -1; diagonal <= 1; diagonal += 2) {
        float denominator = direction.z - float(diagonal) * direction.x;
        if (abs(denominator) < 1e-6) continue;

        float time = (float(diagonal) * localOrigin.x - localOrigin.z) / denominator;
        if (time < entry || time >= exit) continue;
        vec3 hit = localOrigin + time * direction;
        if (abs(hit.x) > cutoutHalfWidth || hit.y < 0.0 || hit.y > 1.0) continue;
        // The vanilla north and east faces reverse U along X.
        if (work <= 0) return -1.0;
        --work;
        if (blockCutoutCovers(hit, denominator < 0.0, texelMin, texelMax, atlasSize)) return 0.0;
    }
    return 1.0;
}

void cutoutOwnerCellBounds(vec3 origin, vec3 direction, float entry, float exit,
        out ivec3 first, out ivec3 last) {
    vec3 start = origin + entry * direction;
    vec3 end = origin + exit * direction;
    // Random model offsets can put a plane in the adjacent column or below its owner.
    first = max(ivec3(floor(min(start, end) - vec3(cutoutOverhang, 0.0, cutoutOverhang))), ivec3(0));
    last = min(ivec3(floor(max(start, end) + vec3(cutoutOverhang))), lpvSize - 1);
}

float blockCutoutTransmission(vec3 origin, vec3 direction, float entry, float exit, inout int work, out uint flags) {
    flags = 0u;
    if (entry >= exit) return 1.0;

    ivec3 first, last;
    cutoutOwnerCellBounds(origin, direction, entry, exit, first, last);
    for (int z = first.z; z <= last.z; ++z) {
        for (int y = first.y; y <= last.y; ++y) {
            for (int x = first.x; x <= last.x; ++x) {
                ivec3 cell = ivec3(x, y, z);
                if (!opticalCellKnown(cell)) {
                    flags = directMissingBaseline;
                    return 0.0;
                }
                if (materialShape(opticalMaterial(cell)) == OPTICAL_CROSS_PLANE && !blockCutoutRecordUsable(cell)) {
                    flags = directUnsupportedTopology;
                    return 0.0;
                }
                float transmission = blockCutoutTransmission(cell, origin, direction, entry, exit, work);
                if (transmission < 0.0) flags = directWorkExhausted;
                if (transmission <= 0.0) return 0.0;
            }
        }
    }
    return 1.0;
}

#endif
