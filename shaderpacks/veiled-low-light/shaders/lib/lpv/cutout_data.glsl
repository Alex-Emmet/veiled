#ifndef VEILED_LPV_CUTOUT_DATA_GLSL
#define VEILED_LPV_CUTOUT_DATA_GLSL

#include "/lib/lpv/generated_support.glsl"

const float cutoutHalfWidth = 0.45;

uint packCutoutPair(vec2 value) {
    uvec2 encoded = uvec2(round(clamp(value, 0.0, 1.0) * 65535.0));
    return encoded.x | (encoded.y << 16u);
}

vec2 unpackCutoutPair(uint value) {
    return vec2(value & 65535u, value >> 16u) / 65535.0;
}

#endif
