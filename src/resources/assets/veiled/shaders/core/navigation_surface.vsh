#version 330
#extension GL_ARB_separate_shader_objects : require

#include <minecraft:dynamictransforms.glsl>
#include <minecraft:projection.glsl>
#include <veiled:navigation_info.glsl>

layout(location = 0) in vec3 Position;
layout(location = 1) in vec2 UV0;

layout(location = 0) out vec2 texCoord0;
layout(location = 1) out vec3 surfaceLocal;
layout(location = 2) out float routeDistance;

void main() {
    vec3 local = Position;
    float patternDistance = UV0.x;
    if (Shape.x > 0.0) {
        local *= Shape.x - Shape.y * (1.0 - UV0.y);
        patternDistance *= Shape.z;
    }
    gl_Position = ProjMat * ModelViewMat * vec4(local + ModelOffset, 1.0);
    texCoord0 = vec2(patternDistance * Pattern.x + Pattern.y, UV0.y);
    surfaceLocal = local;
    routeDistance = UV0.x;
}
