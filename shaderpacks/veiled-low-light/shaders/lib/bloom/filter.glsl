vec2 bloomUv(vec2 uv, ivec2 extent) {
    vec2 halfTexel = 0.5 / vec2(extent);
    return clamp(uv, halfTexel, 1.0 - halfTexel);
}

float tentWeight(ivec2 offset) {
    return float((2 - abs(offset.x)) * (2 - abs(offset.y))) / 16.0;
}

vec4 bloomTent(sampler2D source, vec2 uv, vec2 stepUv) {
    ivec2 extent = textureSize(source, 0);
    vec4 result = vec4(0.0);
    for (int y = -1; y <= 1; ++y) {
        for (int x = -1; x <= 1; ++x) {
            ivec2 offset = ivec2(x, y);
            result += tentWeight(offset) * textureLod(source, bloomUv(uv + vec2(offset) * stepUv, extent), 0.0);
        }
    }
    return result;
}
