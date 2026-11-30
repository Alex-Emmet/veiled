#ifndef VEILED_CLOUD_SOURCE_GLSL
#define VEILED_CLOUD_SOURCE_GLSL

uniform sampler2D colortex7;

float cloudShapeFromSource(
    vec2 position,
    vec2 period,
    ivec2 textureExtent
) {
    vec2 texel = fract(position / period) * vec2(textureExtent);
    ivec2 center = ivec2(texel);
    if (texelFetch(colortex7, center, 0).a <= 0.04) return 0.0;

    vec2 local = fract(texel) - 0.5;
    float shape = -1.0;
    float joined = 0.0;
    float support = 1.0;

    for (int y = -1; y <= 1; ++y) {
        for (int x = -1; x <= 1; ++x) {
            ivec2 offset = ivec2(x, y);
            ivec2 cell =
                (center + offset + textureExtent) % textureExtent;
            float alpha = texelFetch(colortex7, cell, 0).a;
            if (alpha <= 0.04) {
                if (abs(x) + abs(y) == 1) {
                    float edgeDistance = 0.5 - dot(local, vec2(offset));
                    support = min(support, smoothstep(0.0, 0.24, edgeDistance));
                }
                continue;
            }

            vec2 fromCenter = local - vec2(offset);
            vec2 weight = max(1.0 - abs(fromCenter), 0.0);
            joined += weight.x * weight.y;

            uint seed = uint(cell.x) * 1597334677u
                ^ uint(cell.y) * 3812015801u;
            seed = (seed ^ (seed >> 16u)) * 2246822519u;
            float variation = float(seed & 255u) / 255.0;
            vec2 jitter = vec2(
                float((seed >> 8u) & 255u),
                float((seed >> 16u) & 255u)
            );
            jitter = (jitter / 255.0 - 0.5) * 0.26;
            float radius = mix(0.68, 0.84, variation)
                * mix(0.76, 1.0, alpha);
            float puff = radius - length(fromCenter - jitter);
            float blend =
                max(0.16 - abs(puff - shape), 0.0) / 0.16;
            shape = max(shape, puff) + 0.04 * blend * blend;
        }
    }

    return support * max(
        smoothstep(-0.04, 0.27, shape),
        smoothstep(0.78, 1.0, joined)
    );
}

#endif
