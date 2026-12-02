#ifndef VEILED_REFLECTION_SURFACE_GLSL
#define VEILED_REFLECTION_SURFACE_GLSL

#include "/lib/reflection/surface_catalogue.glsl"
#include "/lib/reflection/ggx.glsl"
#include "/lib/scene/block_atlas.glsl"

uniform sampler2D veiledSurfaceControls;
uniform int veiledReflectionBlockAtlas;

vec4 veiledReflectionBilinear(sampler2D source, ivec2 origin, ivec2 size, vec2 uv, int mip) {
    vec2 position = uv * vec2(size) - 0.5;
    ivec2 corner = ivec2(floor(position));
    ivec2 low = clamp(corner, ivec2(0), size - 1);
    ivec2 high = clamp(corner + 1, ivec2(0), size - 1);
    vec2 blend = fract(position);
    vec4 top = mix(texelFetch(source, origin + low, mip),
        texelFetch(source, origin + ivec2(high.x, low.y), mip), blend.x);
    vec4 bottom = mix(texelFetch(source, origin + ivec2(low.x, high.y), mip),
        texelFetch(source, origin + high, mip), blend.x);
    return mix(top, bottom, blend.y);
}

vec4 veiledSurfaceSpriteMip(ivec2 dimensions, int atlasY, vec2 uv, int mip) {
    int atlasX = 0;
    for (int level = 0; level < mip; ++level) atlasX += max(dimensions.x >> level, 1);
    return veiledReflectionBilinear(veiledSurfaceControls, ivec2(atlasX, atlasY),
        max(dimensions >> mip, ivec2(1)), uv, 0);
}

bool veiledReflectionControlsReady(int row) {
    ivec2 extent = textureSize(veiledSurfaceControls, 0);
    return extent.x >= 4 && extent.y > row
        && all(equal(texelFetch(veiledSurfaceControls, ivec2(0), 0), veiledSurfaceCatalogueStamp));
}

vec4 veiledSampleSurfaceSprite(vec4 size, vec2 uv, float lod) {
    ivec2 dimensions = ivec2(size.xy);
    int topMip = int(size.w);
    float level = clamp(lod, 0.0, float(topMip));
    int lower = int(level);
    vec4 value = veiledSurfaceSpriteMip(dimensions, int(size.z), uv, lower);
    if (lower == topMip) return value;
    return mix(value, veiledSurfaceSpriteMip(dimensions, int(size.z), uv, lower + 1), fract(level));
}

int veiledReflectionSlotForSprite(int materialId, int spriteSlot) {
    ivec2 slots = veiledReflectionSprites(materialId);
    if (spriteSlot < 0 || slots.y == 0 || !veiledReflectionControlsReady(max(spriteSlot + 1, slots.x + slots.y))) {
        return -1;
    }

    vec4 spriteBounds = texelFetch(veiledSurfaceControls, ivec2(0, spriteSlot + 1), 0);
    for (int slot = slots.x; slot < slots.x + slots.y; ++slot) {
        vec4 bounds = texelFetch(veiledSurfaceControls, ivec2(0, slot + 1), 0);
        vec4 size = texelFetch(veiledSurfaceControls, ivec2(1, slot + 1), 0);
        if (size.x > 0.0 && all(equal(bounds, spriteBounds))) return slot;
    }
    return -1;
}

int veiledReflectionSpriteTopMip(vec4 descriptor) {
    int blockAtlasMip = int(texelFetch(veiledSurfaceControls, ivec2(1, 0), 0).r);
    return min(int(descriptor.w), blockAtlasMip);
}

vec4 veiledSurfaceSpriteControls(int slot, vec2 spriteUv, float lod) {
    if (slot < 0 || !veiledReflectionControlsReady(slot + 1)) return vec4(0.0);
    vec4 size = texelFetch(veiledSurfaceControls, ivec2(1, slot + 1), 0);
    if (size.x <= 0.0) return vec4(0.0);
    return veiledSampleSurfaceSprite(size, spriteUv, min(lod, float(veiledReflectionSpriteTopMip(size))));
}

bool veiledReflectionSpriteColor(int slot, vec2 spriteUv, float lod, out vec4 color) {
    vec4 descriptor = texelFetch(veiledSurfaceControls, ivec2(1, slot + 1), 0);
    vec4 bounds = texelFetch(veiledSurfaceControls, ivec2(0, slot + 1), 0);
    ivec2 extent = textureSize(veiledBlockAtlas, 0);
    ivec2 start = ivec2(round(bounds.xy * vec2(extent)));
    ivec2 finish = ivec2(round(bounds.zw * vec2(extent)));
    ivec2 size = ivec2(descriptor.xy);
    int topMip = veiledReflectionSpriteTopMip(descriptor);
    if (topMip < 0 || any(notEqual(finish - start, size))
            || any(lessThan(start, ivec2(0))) || any(greaterThan(finish, extent))) return false;

    float level = clamp(lod, 0.0, float(topMip));
    int lower = int(level);
    color = veiledReflectionBilinear(veiledBlockAtlas, start >> lower, max(size >> lower, ivec2(1)), spriteUv, lower);
    if (lower < topMip) {
        int upper = lower + 1;
        vec4 next = veiledReflectionBilinear(veiledBlockAtlas, start >> upper, max(size >> upper, ivec2(1)), spriteUv, upper);
        color = mix(color, next, fract(level));
    }
    return true;
}

vec4 veiledSurfaceAtlasControls(int materialId, vec2 atlasUv, float lod) {
    ivec2 slots = veiledReflectionSprites(materialId);
    if (slots.y == 0 || !veiledReflectionControlsReady(slots.x + slots.y)) return vec4(0.0);

    for (int index = slots.x + 1; index <= slots.x + slots.y; ++index) {
        vec4 bounds = texelFetch(veiledSurfaceControls, ivec2(0, index), 0);
        vec4 size = texelFetch(veiledSurfaceControls, ivec2(1, index), 0);
        if (size.x <= 0.0 || any(lessThan(atlasUv, bounds.xy)) || any(greaterThan(atlasUv, bounds.zw))) continue;

        return veiledSampleSurfaceSprite(size, (atlasUv - bounds.xy) / (bounds.zw - bounds.xy), lod);
    }
    return vec4(0.0);
}

vec3 veiledReflectionMoments(int materialId, vec2 atlasUv, float lod) {
    if (veiledPhysicalMaterial(materialId).lookup == veiledMappedMaterialLookup) return vec3(0.0);
    if (veiledReflectionSprites(materialId).y == 0) return veiledConstantReflection(materialId);
    return veiledSurfaceAtlasControls(materialId, atlasUv, lod).rgb;
}

bool veiledApplyMaterialMap(inout VeiledPhysicalMaterial material, vec4 controls, out vec2 tangentNormal) {
    tangentNormal = vec2(0.0);
    if (material.lookup != veiledMappedMaterialLookup) return false;
    vec3 basis = texelFetch(veiledSurfaceControls, ivec2(1, 0), 0).gba;
    if (controls.a <= 0.0 || basis.x < 1.0
            || any(notEqual(ivec2(basis.yz), ivec2(veiledGgxBasisIntervals + 1, veiledMappedGgxIntervals + 1)))) {
        material = veiledPhysicalMaterial(0);
        return false;
    }

    tangentNormal = controls.yz / controls.a;
    material.alpha = clamp(controls.x / controls.a, 0.0, 1.0);
    material.coverage *= controls.a;
    return true;
}

vec3 veiledGgxReflectance(VeiledPhysicalMaterial material, float nv) {
    if (material.alpha < veiledMinGgxAlpha) return veiledSchlick(material.f0, nv);
    float cosine = pow(clamp(nv, 0.0, 1.0), 1.0 / 3.0) * float(veiledGgxBasisIntervals);
    int index = int(cosine);
    vec2 basis;
    if (material.lookup == veiledMappedMaterialLookup) {
        int firstRow = int(texelFetch(veiledSurfaceControls, ivec2(1, 0), 0).g);
        float alpha = clamp((log2(material.alpha) + 12.0) * (float(veiledMappedGgxIntervals) / 12.0),
            0.0, float(veiledMappedGgxIntervals));
        basis = veiledReflectionBilinear(veiledSurfaceControls, ivec2(0, firstRow),
            ivec2(veiledGgxBasisIntervals + 1, veiledMappedGgxIntervals + 1),
            (vec2(cosine, alpha) + 0.5) / vec2(veiledGgxBasisIntervals + 1, veiledMappedGgxIntervals + 1), 0).rg;
    } else {
        basis = mix(veiledGgxBasis(material.lookup, index),
            veiledGgxBasis(material.lookup, min(index + 1, veiledGgxBasisIntervals)), fract(cosine));
    }
    return mix(vec3(basis.x), vec3(basis.y), material.f0);
}

vec3 veiledMappedNormal(vec3 normal, vec3 dx, vec3 dy, vec2 uvDx, vec2 uvDy, vec2 xy) {
    float determinant = uvDx.x * uvDy.y - uvDx.y * uvDy.x;
    if (abs(determinant) < 1e-14) return normal;
    vec3 tangent = (dx * uvDy.y - dy * uvDx.y) / determinant;
    vec3 bitangent = (dy * uvDx.x - dx * uvDy.x) / determinant;
    tangent -= normal * dot(normal, tangent);
    if (dot(tangent, tangent) < 1e-12 || dot(bitangent, bitangent) < 1e-12) return normal;
    tangent = normalize(tangent);
    vec3 perpendicular = cross(normal, tangent);
    float handedness = dot(perpendicular, bitangent);
    if (abs(handedness) < 1e-6) return normal;
    return normalize(xy.x * tangent + xy.y * sign(handedness) * perpendicular
        + sqrt(max(1.0 - dot(xy, xy), 1e-6)) * normal);
}

#endif
