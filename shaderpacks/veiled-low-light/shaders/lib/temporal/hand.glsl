#ifndef VEILED_TEMPORAL_HAND_GLSL
#define VEILED_TEMPORAL_HAND_GLSL

#include "/lib/lighting/contact_metadata.glsl"

const float handPolicy = -2.0;

float encodeHandNormal(vec3 normal) {
    uvec2 encoded = uvec2(round(encodeOctNormal(normal) * 1023.0));
    return handPolicy - float(encoded.x + (encoded.y << 10u));
}

vec3 decodeHandNormal(float metadata) {
    uint packed = uint(handPolicy - metadata);
    return decodeOctNormal(vec2(packed & 1023u, packed >> 10u) / 1023.0);
}

#endif
