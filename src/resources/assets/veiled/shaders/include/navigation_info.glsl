#ifndef VEILED_NAVIGATION_INFO_GLSL
#define VEILED_NAVIGATION_INFO_GLSL

layout(std140) uniform NavigationInfo {
    vec4 NavigationTint;
    // Texture repeats per distance unit, phase, contrast, distance cutoff.
    vec4 Pattern;
    // Player position relative to the section origin, clipped route-distance start.
    vec4 PlayerAndProgress;
    // Clipped route-distance end and connector displacement.
    vec4 RouteEnd;
    vec4 TextureTangent;
};

#endif
