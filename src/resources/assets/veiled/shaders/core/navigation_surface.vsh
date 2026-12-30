#version 330
#extension GL_ARB_separate_shader_objects : require

#include <minecraft:dynamictransforms.glsl>
#include <minecraft:projection.glsl>
#include <veiled:temporal_frame.glsl>
#include <veiled:navigation_info.glsl>

layout(location = 0) in vec3 Position;
layout(location = 1) in vec2 UV0;

layout(location = 0) out vec2 lineCoord;
layout(location = 1) out vec3 surfaceLocal;

void main() {
    float legLength = length(Leg.xyz);
    vec3 direction = Leg.xyz / legLength;
    // ModelOffset is the leg start relative to the camera, so the quad turns around its own axis to face it.
    vec3 side = cross(direction, ModelOffset);
    if (dot(side, side) < 1e-8) {
        side = cross(direction, abs(direction.y) < 0.9 ? vec3(0.0, 1.0, 0.0) : vec3(1.0, 0.0, 0.0));
    }

    float along = mix(-Range.z, legLength + Range.z, Position.x);
    vec3 local = direction * along + normalize(side) * Range.z * Position.z;
    gl_Position = ProjMat * ModelViewMat * vec4(local + ModelOffset, 1.0);
#ifdef VEILED_GUIDANCE_TEMPORAL
    gl_Position.xy += 2.0 * TemporalJitter.xy * gl_Position.w;
#endif
    lineCoord = vec2(along, UV0.y);
    surfaceLocal = local;
}
