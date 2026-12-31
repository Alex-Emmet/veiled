#version 330
#extension GL_ARB_separate_shader_objects : require

#include <minecraft:oit.glsl>

// Tail to tip from 0 to 1, then edge to edge from -1 to 1.
layout(location = 0) in vec2 dartCoord;
layout(location = 1) in vec4 dartColor;

#ifndef OIT_ALPHA_ONLY
layout(location = 0) out vec4 fragColor;
#endif

void main() {
    // An arrowhead with a notch at the back, measured inward from its outer and inner edges.
    float across = abs(dartCoord.y);
    vec2 inside = vec2(1.0 - dartCoord.x - across, dartCoord.x - 0.4 * (1.0 - across));
    vec2 pixels = inside / max(fwidth(inside), vec2(1e-4));
    float shape = clamp(min(pixels.x, pixels.y), 0.0, 1.0);

    vec4 surface = dartColor;
    // A dark rim keeps the arrowhead apart from the line and a bright sky.
    float rim = 1.0 - smoothstep(0.1, 0.2, min(inside.x, inside.y));
    surface.rgb *= mix(vec3(1.0), vec3(0.22, 0.3, 0.45), rim);
    surface.a *= shape;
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
