#version 330
#extension GL_ARB_separate_shader_objects : require

#include <minecraft:oit.glsl>
#include <veiled:navigation_info.glsl>

// Blocks from the leg start, then edge to edge from -1 to 1.
layout(location = 0) in vec2 lineCoord;
layout(location = 1) in vec3 surfaceLocal;
layout(location = 2) flat in vec2 capLength;

#ifndef OIT_ALPHA_ONLY
layout(location = 0) out vec4 fragColor;
#endif

void main() {
    float along = lineCoord.x;
    float cap = max(max(-along / capLength.x, (along - length(Leg.xyz)) / capLength.y), 0.0);
    float edge = 1.0 - length(vec2(cap, lineCoord.y));
    float coverage = clamp(edge / max(fwidth(edge), 1e-4) + 0.5, 0.0, 1.0);
    // Joined legs overlap by a hair, or rounding would leave pinholes between them.
    const float overlap = -0.003;
    if (along < Range.x || dot(surfaceLocal, StartJoin.xyz) < overlap || dot(surfaceLocal - Leg.xyz, EndJoin.xyz) < overlap) {
        discard;
    }

    vec3 offset = surfaceLocal - PlayerAndRadius.xyz;
    offset.y -= clamp(offset.y, 0.0, Range.z);
    float separation = length(offset);
    float near = smoothstep(PlayerAndRadius.w, PlayerAndRadius.w * 4.0 / 3.0, separation);
    float far = 1.0 - smoothstep(0.75 * Range.w, Range.w, max(separation, Leg.w + along));

    vec4 surface = NavigationTint;
    surface.a *= coverage * near * far;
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
