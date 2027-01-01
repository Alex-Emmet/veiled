#version 330
#extension GL_ARB_separate_shader_objects : require

#include <minecraft:oit.glsl>

// Edge to edge from -1 to 1.
layout(location = 0) in vec2 particleCoord;
layout(location = 1) in vec4 particleColor;

#ifndef OIT_ALPHA_ONLY
layout(location = 0) out vec4 fragColor;
#endif

void main() {
    // A solid core in a soft glow.
    float distance = length(particleCoord);
    float core = 1.0 - smoothstep(0.3, 0.5, distance);
    float glow = 1.0 - smoothstep(0.0, 1.0, distance);

    vec4 surface = particleColor;
    surface.a *= max(core, glow * glow);
    if (surface.a <= 0.0) {
        discard;
    }

    #ifdef OIT_ALPHA_ONLY
    executeAlphaOnlyPhase(gl_FragCoord.z, surface.a);
    #elif defined(VEILED_GUIDANCE_MASK)
    fragColor = vec4(1.0);
    #elif defined(OIT_ACCUMULATE)
    fragColor = sampleColorForAccumulation(surface);
    #else
    fragColor = surface;
    #endif
}
