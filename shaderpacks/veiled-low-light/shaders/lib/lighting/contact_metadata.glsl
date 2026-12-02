#ifndef VEILED_CONTACT_METADATA_GLSL
#define VEILED_CONTACT_METADATA_GLSL

const float surfaceDepthIdentityTolerance = 1.0 / 16777215.0;
const float staticSurfacePolicy = 1.0;
const float celestialContactContribution = 1.0;
const float actorAmbientContribution = 2.0;

vec2 signNotZero(vec2 value) {
    return vec2(
        value.x >= 0.0 ? 1.0 : -1.0,
        value.y >= 0.0 ? 1.0 : -1.0
    );
}

vec2 encodeOctNormal(vec3 normal) {
    normal /= abs(normal.x) + abs(normal.y) + abs(normal.z);
    vec2 encoded = normal.xy;
    if (normal.z < 0.0) {
        encoded = (1.0 - abs(encoded.yx)) * signNotZero(encoded);
    }
    return encoded * 0.5 + 0.5;
}

vec3 decodeOctNormal(vec2 stored) {
    vec2 encoded = stored * 2.0 - 1.0;
    vec3 normal = vec3(
        encoded, 1.0 - abs(encoded.x) - abs(encoded.y)
    );
    float folded = clamp(-normal.z, 0.0, 1.0);
    normal.xy += vec2(
        normal.x >= 0.0 ? -folded : folded,
        normal.y >= 0.0 ? -folded : folded
    );
    return normalize(normal);
}

#endif
