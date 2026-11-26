#ifndef VEILED_GUIDANCE_APPEARANCE_GLSL
#define VEILED_GUIDANCE_APPEARANCE_GLSL

vec4 veiledGuidancePattern(sampler2D pattern, vec2 uv, vec4 tint, float contrast) {
    vec4 texel = texture(pattern, uv);
    texel.a = clamp(0.5 + (texel.a - 0.5) * contrast, 0.0, 1.0);
    return texel * tint;
}

#endif
