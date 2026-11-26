#ifndef VEILED_NAVIGATION_INFO_GLSL
#define VEILED_NAVIGATION_INFO_GLSL

layout(std140) uniform NavigationInfo {
    vec4 NavigationTint;
    // Texture repeats per block, phase, contrast, distance cutoff.
    vec4 Pattern;
    // Player position relative to the section origin, clipped route-distance start.
    vec4 PlayerAndProgress;
    // Outer radius (zero for strips), band width, circumference, clipped route-distance end.
    vec4 Shape;
};

#endif
