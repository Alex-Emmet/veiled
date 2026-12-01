#ifndef VEILED_LPV_CUTOUT_SHADOW_GLSL
#define VEILED_LPV_CUTOUT_SHADOW_GLSL

#include "/lib/lpv/cutout_data.glsl"
#include "/lib/lpv/direct_status.glsl"
#include "/lib/lpv/material.glsl"
#include "/lib/scene/block_atlas.glsl"

uniform usampler3D veiledCutoutsTex;

float blockCutoutOpacity(vec3 hit, bool mirror, ivec2 texelMin, ivec2 texelMax) {
    if (abs(hit.x) > cutoutHalfWidth || hit.y < 0.0 || hit.y > 1.0) return 0.0;

    float u = hit.x / (2.0 * cutoutHalfWidth) + 0.5;
    vec2 uv = vec2(mirror ? 1.0 - u : u, 1.0 - hit.y);
    vec2 texel = mix(vec2(texelMin), vec2(texelMax), uv) - 0.5;
    ivec2 first = ivec2(floor(texel));
    ivec2 low = clamp(first, texelMin, texelMax - 1);
    ivec2 high = clamp(first + 1, texelMin, texelMax - 1);
    vec4 coverage = step(vec4(0.1), vec4(
        texelFetch(veiledBlockAtlas, low, 0).a,
        texelFetch(veiledBlockAtlas, ivec2(high.x, low.y), 0).a,
        texelFetch(veiledBlockAtlas, ivec2(low.x, high.y), 0).a,
        texelFetch(veiledBlockAtlas, high, 0).a));
    vec2 weight = fract(texel);
    return mix(mix(coverage.x, coverage.y, weight.x), mix(coverage.z, coverage.w, weight.x), weight.y);
}

bool blockCutoutRecordUsable(ivec3 cell) {
    uvec4 record = texelFetch(veiledCutoutsTex, cell, 0);
    if (record.w == 0u) return false;
    vec2 atlasSize = vec2(textureSize(veiledBlockAtlas, 0));
    ivec2 texelMin = ivec2(round(unpackCutoutPair(record.y) * atlasSize));
    ivec2 texelMax = ivec2(round(unpackCutoutPair(record.z) * atlasSize));
    return all(greaterThanEqual(texelMax - texelMin, ivec2(2)));
}

float blockCutoutTransmission(ivec3 cell, vec3 origin, vec3 direction, float entry, float exit) {
    uvec4 record = texelFetch(veiledCutoutsTex, cell, 0);
    if (record.w == 0u) return 1.0;

    ivec2 atlasSize = textureSize(veiledBlockAtlas, 0);
    ivec2 texelMin = clamp(ivec2(round(unpackCutoutPair(record.y) * vec2(atlasSize))), ivec2(0), atlasSize);
    ivec2 texelMax = clamp(ivec2(round(unpackCutoutPair(record.z) * vec2(atlasSize))), ivec2(0), atlasSize);
    if (any(lessThan(texelMax - texelMin, ivec2(2)))) return 1.0;

    vec2 center = unpackCutoutPair(record.x);
    float bottom = uintBitsToFloat(record.w - 1u);
    vec3 localOrigin = origin - vec3(cell) - vec3(center.x, bottom, center.y);
    float transmission = 1.0;
    for (int diagonal = -1; diagonal <= 1; diagonal += 2) {
        float denominator = direction.z - float(diagonal) * direction.x;
        if (abs(denominator) < 1e-6) continue;

        float time = (float(diagonal) * localOrigin.x - localOrigin.z) / denominator;
        if (time < entry || time >= exit) continue;
        // The vanilla north and east faces reverse U along X.
        transmission *= 1.0 - blockCutoutOpacity(
            localOrigin + time * direction, denominator < 0.0, texelMin, texelMax);
    }
    return transmission;
}

float blockCutoutTransmission(vec3 origin, vec3 direction, float entry, float exit, out uint flags) {
    flags = 0u;
    if (entry >= exit) return 1.0;

    vec3 start = origin + entry * direction;
    vec3 end = origin + exit * direction;
    // Random model offsets can put a plane in the adjacent column or below its owner.
    ivec3 first = max(ivec3(floor(min(start, end) - vec3(cutoutOverhang, 0.0, cutoutOverhang))), ivec3(0));
    ivec3 last = min(ivec3(floor(max(start, end) + vec3(cutoutOverhang))), lpvSize - 1);
    float transmission = 1.0;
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
                transmission *= blockCutoutTransmission(cell, origin, direction, entry, exit);
                if (transmission <= 0.0) return 0.0;
            }
        }
    }
    return transmission;
}

#endif
