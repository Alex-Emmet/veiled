#ifndef VEILED_NAVIGATION_INFO_GLSL
#define VEILED_NAVIGATION_INFO_GLSL

layout(std140) uniform NavigationInfo {
    vec4 NavigationTint;
    // Texture repeats per block, phase, contrast, visibility distance.
    vec4 Pattern;
    // Player's feet relative to the leg start, hidden radius.
    vec4 PlayerAndRadius;
    // Leg direction times length, line distance from the player to the leg start.
    vec4 Leg;
    // Drawn range in blocks from the leg start, half width, player height.
    vec4 Range;
    // Sides of the joins that belong to this leg.
    vec4 StartJoin;
    vec4 EndJoin;
};

#endif
