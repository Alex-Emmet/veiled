#version 330
#extension GL_ARB_separate_shader_objects : require

#include <minecraft:dynamictransforms.glsl>
#include <minecraft:globals.glsl>
#include <minecraft:projection.glsl>
#include <veiled:temporal_frame.glsl>
#include <veiled:navigation_info.glsl>

layout(location = 0) in vec3 Position;

layout(location = 0) out vec2 lineCoord;
layout(location = 1) out vec3 surfaceLocal;
layout(location = 2) flat out vec2 capLength;

void main() {
    float legLength = length(Leg.xyz);
    vec3 direction = Leg.xyz / legLength;
    // ModelOffset is the leg start relative to the camera, so the quad turns around its own axis to face it.
    vec3 side = cross(direction, ModelOffset);
    if (dot(side, side) < 1e-8) {
        side = cross(direction, abs(direction.y) < 0.9 ? vec3(0.0, 1.0, 0.0) : vec3(1.0, 0.0, 0.0));
    }

    // Caps grow with the slant of the leg at each end, so corners look round from every side.
    capLength = Range.y / max(vec2(length(cross(direction, normalize(ModelOffset))),
        length(cross(direction, normalize(ModelOffset + Leg.xyz)))), 0.25);
    float along = mix(-capLength.x, legLength + capLength.y, Position.x);
    // One more pixel on each side leaves room to smooth the edge of a distant line.
    float depth = max((ProjMat * ModelViewMat * vec4(direction * along + ModelOffset, 1.0)).w, 0.0);
    float across = Position.z * (1.0 + 2.0 * depth / (abs(ProjMat[1][1]) * ScreenSize.y * Range.y));
    vec3 local = direction * along + normalize(side) * Range.y * across;
    gl_Position = ProjMat * ModelViewMat * vec4(local + ModelOffset, 1.0);
#ifdef VEILED_GUIDANCE_TEMPORAL
    gl_Position.xy += 2.0 * TemporalJitter.xy * gl_Position.w;
#endif
    lineCoord = vec2(along, across);
    surfaceLocal = local;
}
