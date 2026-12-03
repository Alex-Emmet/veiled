#ifndef VEILED_REFLECTION_HIT_COLOR_GLSL
#define VEILED_REFLECTION_HIT_COLOR_GLSL

#include "/lib/reflection/surface.glsl"
#include "/lib/scene/block_atlas.glsl"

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

#endif
