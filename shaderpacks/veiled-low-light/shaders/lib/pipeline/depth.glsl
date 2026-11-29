#ifndef VEILED_DEPTH_GLSL
#define VEILED_DEPTH_GLSL

#include "/lib/temporal/jitter.glsl"

uniform sampler2D depthtex0;
uniform sampler2D depthtex2;
uniform mat4 gbufferProjection;
uniform mat4 gbufferProjectionInverse;

vec3 viewPointAtDepth(vec2 fullUv, float depth) {
    vec4 point = gbufferProjectionInverse * vec4(
        (fullUv - taaCurrentJitterUv()) * 2.0 - 1.0, depth * 2.0 - 1.0, 1.0
    );
    return point.xyz / point.w;
}

#endif
