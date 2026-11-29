#version 330
#extension GL_ARB_separate_shader_objects : require

#include <minecraft:oit.glsl>
#include <veiled:guidance_appearance.glsl>
#include <veiled:navigation_info.glsl>

uniform sampler2D Sampler0;

layout(location = 0) in vec2 texCoord0;
layout(location = 1) in vec3 surfaceLocal;
layout(location = 2) in float routeDistance;

#ifndef OIT_ALPHA_ONLY
layout(location = 0) out vec4 fragColor;
#endif

void main() {
    vec3 delta = surfaceLocal - PlayerAndProgress.xyz;
    if (routeDistance < PlayerAndProgress.w || routeDistance > RouteEnd.x) {
        discard;
    }
    if (dot(delta, delta) > Pattern.w * Pattern.w) {
        discard;
    }

    bool corner = dot(TextureTangent.xyz, TextureTangent.xyz) == 0.0 && dot(RouteEnd.yzw, RouteEnd.yzw) == 0.0;
    vec4 surface = NavigationTint * vec4(1.0, 1.0, 1.0, 0.3);
    if (!corner) {
        vec2 uv = vec2(texCoord0.x, clamp(texCoord0.y, 0.001, 0.999));
        surface = veiledGuidancePattern(Sampler0, uv, NavigationTint, Pattern.z);
    }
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
