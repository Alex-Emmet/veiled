#version 330
#extension GL_ARB_separate_shader_objects : require

#include <minecraft:dynamictransforms.glsl>
#include <minecraft:projection.glsl>
#include <veiled:temporal_frame.glsl>

layout(location = 0) in vec3 Position;
layout(location = 1) in vec2 UV0;
layout(location = 2) in vec4 Color;

layout(location = 0) out vec2 particleCoord;
layout(location = 1) out vec4 particleColor;

void main() {
    gl_Position = ProjMat * ModelViewMat * vec4(Position, 1.0);
#ifdef VEILED_GUIDANCE_TEMPORAL
    gl_Position.xy += 2.0 * TemporalJitter.xy * gl_Position.w;
#endif
    particleCoord = UV0;
    particleColor = Color;
}
