#ifndef VEILED_SCENE_BLOCK_ATLAS_GLSL
#define VEILED_SCENE_BLOCK_ATLAS_GLSL

uniform sampler2D veiledBlockAtlas;

uniform int veiledBlockAtlasMip;

vec4 veiledSpriteBilinear(sampler2D source, ivec2 origin, ivec2 size, vec2 uv, int mip) {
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

bool veiledSampleBlockSprite(vec4 bounds, ivec2 size, vec2 spriteUv, float lod, int topMip, out vec4 color) {
    ivec2 extent = textureSize(veiledBlockAtlas, 0);
    ivec2 start = ivec2(round(bounds.xy * vec2(extent)));
    ivec2 finish = ivec2(round(bounds.zw * vec2(extent)));
    if (topMip < 0 || any(lessThanEqual(size, ivec2(0))) || any(notEqual(finish - start, size))
            || any(lessThan(start, ivec2(0))) || any(greaterThan(finish, extent))) return false;

    // Stitcher alignment determines whether a whole mip texel belongs to this sprite.
    int alignment = start.x | start.y | size.x | size.y;
    while (topMip > 0 && (alignment & ((1 << topMip) - 1)) != 0) --topMip;

    float level = clamp(lod, 0.0, float(topMip));
    int lower = int(level);
    color = veiledSpriteBilinear(veiledBlockAtlas, start >> lower, max(size >> lower, ivec2(1)), spriteUv, lower);
    if (lower < topMip) {
        int upper = lower + 1;
        vec4 next = veiledSpriteBilinear(veiledBlockAtlas, start >> upper, max(size >> upper, ivec2(1)), spriteUv, upper);
        color = mix(color, next, fract(level));
    }
    return true;
}

ivec2 veiledBlockSpriteSize(vec4 bounds) {
    vec2 extent = vec2(textureSize(veiledBlockAtlas, 0));
    return ivec2(round(bounds.zw * extent)) - ivec2(round(bounds.xy * extent));
}

#endif
