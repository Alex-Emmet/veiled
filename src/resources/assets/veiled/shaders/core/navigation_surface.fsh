#version 330
#extension GL_ARB_separate_shader_objects : require

#include <minecraft:oit.glsl>
#include <veiled:guidance_appearance.glsl>
#include <veiled:navigation_info.glsl>

uniform sampler2D Sampler0;

layout(location = 0) in vec2 lineCoord;
layout(location = 1) in vec3 surfaceLocal;

#ifndef OIT_ALPHA_ONLY
layout(location = 0) out vec4 fragColor;
#endif

void main() {
    float along = lineCoord.x;
    vec2 stretch = vec2(length(vec2(dFdx(along), dFdy(along))) * Pattern.x,
        length(vec2(dFdx(lineCoord.y), dFdy(lineCoord.y))));
    if (along < Range.x || along > Range.y || dot(surfaceLocal, StartJoin.xyz) < 0.0
            || dot(surfaceLocal - Leg.xyz, EndJoin.xyz) < 0.0) {
        discard;
    }
    vec2 cap = vec2(max(max(-along, along - length(Leg.xyz)), 0.0), (lineCoord.y * 2.0 - 1.0) * Range.z);
    if (cap.x > 0.0 && dot(cap, cap) > Range.z * Range.z) {
        discard;
    }

    vec3 offset = surfaceLocal - PlayerAndRadius.xyz;
    offset.y -= clamp(offset.y, 0.0, Range.w);
    float separation = length(offset);
    float near = smoothstep(PlayerAndRadius.w, PlayerAndRadius.w * 4.0 / 3.0, separation);
    float far = 1.0 - smoothstep(0.75 * Pattern.w, Pattern.w, max(separation, Leg.w + along));

    vec2 uv = vec2(along * Pattern.x + Pattern.y, clamp(lineCoord.y, 0.001, 0.999));
    vec4 surface = veiledGuidancePattern(Sampler0, uv, NavigationTint, Pattern.z);
    // Seen from its end the pattern squashes into noise, so it turns into a plain band.
    vec4 band = vec4(NavigationTint.rgb, NavigationTint.a * 0.9 * smoothstep(0.0, 0.3, 1.0 - abs(lineCoord.y * 2.0 - 1.0)));
    surface = mix(surface, band, smoothstep(1.2, 2.5, stretch.x / max(stretch.y, 1e-6)));
    surface.a *= near * far;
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
