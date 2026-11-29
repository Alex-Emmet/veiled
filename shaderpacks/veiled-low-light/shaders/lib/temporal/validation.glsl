#ifndef VEILED_TEMPORAL_VALIDATION_GLSL
#define VEILED_TEMPORAL_VALIDATION_GLSL

#include "/lib/temporal/jitter.glsl"
#include "/lib/lighting/contact_metadata.glsl"

uniform sampler2D colortex16;

#ifndef VEILED_FRAME_COUNTER
#define VEILED_FRAME_COUNTER
uniform int frameCounter;
#endif


bool finiteVector(vec4 value) {
    return !any(isnan(value)) && !any(isinf(value));
}

bool taaPreviousDescriptor(ivec2 extent, out vec2 jitter) {
    jitter = vec2(0.0);
    if (!taaActiveView() || !veiledTaaConsecutive || frameCounter <= 0) return false;

    vec4 identity = texelFetch(colortex16, ivec2(0, 0), 0);
    vec4 state = texelFetch(colortex16, ivec2(1, 0), 0);
    if (!finiteVector(state) || state.w != 1.0 || state.z != float(frameCounter - 1)
            || any(notEqual(identity, vec4(vec2(extent), veiledTaaEpoch)))
            || any(notEqual(state.xy, veiledTaaJitterUv.zw))) return false;

    jitter = state.xy;
    return true;
}

#endif
