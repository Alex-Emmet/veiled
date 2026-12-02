#ifndef VEILED_CLOUD_SHAPE_FIELD_GLSL
#define VEILED_CLOUD_SHAPE_FIELD_GLSL

uniform sampler2D colortex10;

float sampleCloudField(sampler2D field, vec2 position, vec2 period) {
    vec2 extent = vec2(textureSize(field, 0));
    vec2 uv = (fract(position / period) * (extent - 2.0) + 1.0) / extent;
    return textureLod(field, uv, 0.0).r;
}

vec2 cloudFieldPosition(vec2 fragment, ivec2 extent) {
    return (fragment - 1.0) / vec2(extent - 2);
}

#endif
