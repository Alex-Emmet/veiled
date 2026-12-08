#ifndef VEILED_REFLECTION_HIT_COLOR_GLSL
#define VEILED_REFLECTION_HIT_COLOR_GLSL

#include "/lib/reflection/surface.glsl"
#include "/lib/scene/block_atlas.glsl"

bool veiledReflectionAtlasColor(vec4 bounds, vec2 atlasUv, float lod, out vec4 color) {
    if (any(lessThanEqual(bounds.zw, bounds.xy))) return false;
    return veiledSampleBlockSprite(bounds, veiledBlockSpriteSize(bounds),
        (atlasUv - bounds.xy) / (bounds.zw - bounds.xy), lod, veiledBlockAtlasMip, color);
}

bool veiledReflectionSpriteColor(int slot, vec2 spriteUv, float lod, out vec4 color) {
    vec4 descriptor = texelFetch(veiledSurfaceControls, ivec2(1, slot + 1), 0);
    vec4 bounds = texelFetch(veiledSurfaceControls, ivec2(0, slot + 1), 0);
    return veiledSampleBlockSprite(bounds, ivec2(descriptor.xy), spriteUv, lod,
        veiledReflectionSpriteTopMip(descriptor), color);
}

#endif
