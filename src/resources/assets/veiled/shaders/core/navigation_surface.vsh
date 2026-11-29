#version 330
#extension GL_ARB_separate_shader_objects : require

#include <minecraft:dynamictransforms.glsl>
#include <minecraft:projection.glsl>
#include <veiled:temporal_frame.glsl>
#include <veiled:navigation_info.glsl>

layout(location = 0) in vec3 Position;
layout(location = 1) in vec2 UV0;

layout(location = 0) out vec2 texCoord0;
layout(location = 1) out vec3 surfaceLocal;
layout(location = 2) out float routeDistance;

void main() {
    vec3 local = Position;
    vec3 connector = RouteEnd.yzw;
    float patternDistance = dot(Position, TextureTangent.xyz);
    if (dot(connector, connector) > 0.0) {
        vec3 lateral = cross(vec3(0.0, 1.0, 0.0), connector);
        if (dot(lateral, lateral) < 1e-8) {
            lateral = cross(vec3(1.0, 0.0, 0.0), connector);
        }
        local = connector * Position.x + normalize(lateral) * Position.z;
        patternDistance = UV0.x;
    }
    gl_Position = ProjMat * ModelViewMat * vec4(local + ModelOffset, 1.0);
#ifdef VEILED_GUIDANCE_TEMPORAL
    gl_Position.xy += 2.0 * TemporalJitter.xy * gl_Position.w;
#endif
    texCoord0 = vec2(patternDistance * Pattern.x + Pattern.y, UV0.y);
    surfaceLocal = local;
    routeDistance = UV0.x;
}
