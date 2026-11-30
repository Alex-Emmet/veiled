#ifndef VEILED_REFLECTION_SURFACE_GLSL
#define VEILED_REFLECTION_SURFACE_GLSL

#include "/lib/reflection/surface_catalogue.glsl"

uniform sampler2D veiledSurfaceControls;

vec3 veiledSpriteMoment(ivec2 dimensions, int atlasY, vec2 uv, int mip) {
    int atlasX = 0;
    for (int level = 0; level < mip; ++level) atlasX += max(dimensions.x >> level, 1);
    ivec2 size = max(dimensions >> mip, ivec2(1));
    vec2 position = uv * vec2(size) - 0.5;
    ivec2 corner = ivec2(floor(position));
    ivec2 low = clamp(corner, ivec2(0), size - 1);
    ivec2 high = clamp(corner + 1, ivec2(0), size - 1);
    vec2 blend = fract(position);
    ivec2 origin = ivec2(atlasX, atlasY);
    vec3 top = mix(texelFetch(veiledSurfaceControls, origin + low, 0).rgb,
        texelFetch(veiledSurfaceControls, origin + ivec2(high.x, low.y), 0).rgb, blend.x);
    vec3 bottom = mix(texelFetch(veiledSurfaceControls, origin + ivec2(low.x, high.y), 0).rgb,
        texelFetch(veiledSurfaceControls, origin + high, 0).rgb, blend.x);
    return mix(top, bottom, blend.y);
}

vec3 veiledReflectionMoments(int materialId, vec2 atlasUv, float lod) {
    ivec2 slots = veiledReflectionSprites(materialId);
    if (slots.y == 0) return veiledConstantReflection(materialId);

    ivec2 extent = textureSize(veiledSurfaceControls, 0);
    if (extent.x < 4 || extent.y <= slots.x + slots.y
            || any(notEqual(texelFetch(veiledSurfaceControls, ivec2(0), 0), veiledSurfaceCatalogueStamp))) {
        return vec3(0.0);
    }

    for (int index = slots.x + 1; index <= slots.x + slots.y; ++index) {
        vec4 bounds = texelFetch(veiledSurfaceControls, ivec2(0, index), 0);
        vec4 size = texelFetch(veiledSurfaceControls, ivec2(1, index), 0);
        if (size.x <= 0.0 || any(lessThan(atlasUv, bounds.xy)) || any(greaterThan(atlasUv, bounds.zw))) continue;

        vec2 uv = (atlasUv - bounds.xy) / (bounds.zw - bounds.xy);
        ivec2 dimensions = ivec2(size.xy);
        int topMip = int(size.w);
        float level = clamp(lod, 0.0, float(topMip));
        int lower = int(level);
        vec3 moments = veiledSpriteMoment(dimensions, int(size.z), uv, lower);
        if (lower == topMip) return moments;
        return mix(moments, veiledSpriteMoment(dimensions, int(size.z), uv, lower + 1), fract(level));
    }
    return vec3(0.0);
}

#endif
