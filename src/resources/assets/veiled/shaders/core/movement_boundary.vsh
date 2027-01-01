#version 330
#extension GL_ARB_separate_shader_objects : require

#include <minecraft:dynamictransforms.glsl>
#include <minecraft:projection.glsl>
#include <veiled:temporal_frame.glsl>

layout(location = 0) in vec3 Position;
layout(location = 1) in vec2 UV0;
layout(location = 2) in vec4 Color;

layout(location = 0) out vec2 texCoord0;
layout(location = 1) out vec3 surfaceLocal;
layout(location = 2) out float farFraction;
layout(location = 3) out float heightFade;
layout(location = 4) flat out int part;
layout(location = 5) out vec2 creaseOffset;

void main() {
    gl_Position = ProjMat * ModelViewMat * vec4(Position + ModelOffset, 1.0);
#ifdef VEILED_GUIDANCE_TEMPORAL
    gl_Position.xy += 2.0 * TemporalJitter.xy * gl_Position.w;
#endif
    texCoord0 = (TextureMat * vec4(UV0, 0.0, 1.0)).xy;
    surfaceLocal = Position;
    farFraction = Color.a;
    int flags = int(Color.r * 255.0 + 0.5);
    heightFade = float(flags & 1);
    part = flags & 6;
    creaseOffset = Color.gb;
}
