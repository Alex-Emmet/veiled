#ifndef VEILED_TEMPORAL_ACTOR_GLSL
#define VEILED_TEMPORAL_ACTOR_GLSL

#include "/lib/lighting/contact_metadata.glsl"
#include "/lib/pipeline/generated_contract.glsl"

bool actorTemporalPolicy(float policy) {
    return policy >= float(VEILED_TEMPORAL_ACTOR_FIRST_OWNER) && policy <= float(VEILED_TEMPORAL_ACTOR_LAST_OWNER);
}

float packActorNormal(vec3 normal) {
    uvec2 encoded = uvec2(round(encodeOctNormal(normal) * 1023.0));
    return float(1u + encoded.x + (encoded.y << 10u));
}

vec3 unpackActorNormal(float normalCode) {
    uint bits = uint(normalCode) - 1u;
    return decodeOctNormal(vec2(bits & 1023u, bits >> 10u) / 1023.0);
}

#if defined(VEILED_TEMPORAL_MOTION_ACTIVE)
uniform sampler2D colortex24;

bool reprojectActor(ivec2 pixel, vec2 jitter, out vec2 previousUv,
        out float previousDepth, out vec3 previousNormal) {
    vec4 motion = texelFetch(colortex24, pixel, 0);
    if (!(motion.z > 0.0 && motion.w >= 1.0 && motion.w <= 1048576.0)
            || any(isnan(motion)) || any(isinf(motion))) return false;

    previousUv = motion.xy + jitter;
    previousDepth = motion.z;
    previousNormal = unpackActorNormal(motion.w);
    return all(greaterThanEqual(previousUv, vec2(0.0))) && all(lessThan(previousUv, vec2(1.0)));
}
#endif

#endif
